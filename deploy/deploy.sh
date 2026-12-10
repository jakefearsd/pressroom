#!/usr/bin/env bash
# Deploy or upgrade the production stack.
#
# There is almost nothing left here, and that is the point. Ordering used to
# live in this script -- bring postgres up, wait, copy migrate.sh into its
# container, run it, then start the app -- and now lives in
# docker-compose.prod.yml as depends_on conditions, where `docker compose up
# -d` enforces it whether or not anyone runs this file. What remains is a
# convenience wrapper: pull, up, and wait for health with a real timeout,
# then check for an admin account and say how to create one if none exists,
# and clear out old images.
#
# Usage:
#   ./deploy.sh [--no-prune] [--no-pull] [--migrate-postgres-only]
#
#   --no-prune keep every image. By default, once the app is healthy, the
#              release it runs and the KEEP_PREVIOUS (2) newest other releases
#              stay (the two before it, or a newer one after a rollback), for
#              the app image and the caddy image alike; older
#              release tags of those two images are removed, then dangling
#              images (`docker image prune -f`). Other images on the host are
#              never touched by tag. A removal that fails is a warning, never
#              a failed deploy. (--prune, the opt-in before this was the
#              default, is still accepted and changes nothing.)
#   --no-pull  start the images already on this host; for images built
#              here (the cutover rehearsal), which no registry holds
#
#   --migrate-postgres-only
#              do the PostgreSQL major-version migration (below) if one is
#              due, and nothing else: no stack start, no health check. For
#              ./pressroom, the dev entry point, which shares this code.
#
# PostgreSQL major upgrades. The compose file pins one PostgreSQL major, and
# the image keeps each major's cluster in its own directory of the data volume
# (/var/lib/postgresql/<major>/docker). A newer image started on a volume that
# holds only an older cluster REFUSES to start ("old databases", exit 1) and
# leaves an empty <major>/ directory behind, so before the stack starts this
# script looks: an older cluster and none of the image's major means
# "migrate", by dump and restore (the databases here are small). In order:
# stop every service that writes; dump the old cluster's roles
# (pg_dumpall --globals-only) and database (pg_dump -Fc) into BACKUP_HOST_DIR
# as pressroom-preupgrade<old>-<stamp>.dump and
# pressroom-globals-preupgrade<old>-<stamp>.sql; build the new cluster in a
# temporary container that sees only the new major's directory; restore the
# roles (the bootstrap role already exists: that one error is expected and
# nothing else may fail) and the database; verify that every table's row
# count and every role's LOGIN flag and password hash match the old cluster.
# Any failure stops here, deletes the half-built new directory, exits non-zero
# and says how to roll back. The old cluster's directory is NEVER modified or
# deleted: removing it is a later, manual step (docker_deployment.md,
# "Upgrading PostgreSQL across a major version").
#
# Run from the directory holding the compose files and .env.
#
# The one thing it may write: a COMPOSE_FILE line, when .env has none.
# Umami and listmonk are not deployed here: they run in the back-office
# suite (wiki SimpleAgilityBackOfficeSuite), which Pressroom reaches through
# the ANALYTICS_UPSTREAM and PRESSROOM_ANALYTICS_*/PRESSROOM_NEWSLETTER_*
# settings in .env, and which keeps their secrets.
set -euo pipefail

# No -f: the compose files are COMPOSE_FILE in .env (below), which plain
# `docker compose` reads by itself, so this script and the operator's own
# commands always see the same files.
COMPOSE=(docker compose)
# What a .env without the line gets.
DEFAULT_COMPOSE_FILES="docker-compose.prod.yml"

PRUNE=1
# The releases kept besides the running one: a rollback to either needs no pull.
KEEP_PREVIOUS=2
PULL=1
MIGRATE_ONLY=0
for arg in "$@"; do
    case "$arg" in
        --prune) ;;
        --no-prune) PRUNE=0 ;;
        --no-pull) PULL=0 ;;
        --migrate-postgres-only) MIGRATE_ONLY=1 ;;
        -h|--help)
            awk '/^#!/{next} !/^#/{exit} {sub(/^# ?/,""); print}' "$0"
            exit 0 ;;
        *)
            echo "Unknown argument: ${arg}" >&2
            exit 2 ;;
    esac
done

if [[ ! -f .env ]]; then
    echo "Missing .env in $(pwd). Make it from env.example, attached to the GitHub Release." >&2
    exit 1
fi

# env.example ships every secret as a changeme-... placeholder, and those
# satisfy compose's ${VAR:?} checks: a .env copied without editing would
# start a stack whose passwords are printed in a public repository. Refused
# here, before anything is pulled, started or written. Names only, never
# values. A commented-out line is not a setting and is not checked.
refuse_placeholder_secrets() {
    local env_file="${1:-.env}" placeholders
    placeholders=$(sed -n -E "s/^[[:space:]]*(export[[:space:]]+)?([A-Za-z_][A-Za-z0-9_]*)=[\"']?changeme.*/\2/p" \
        "${env_file}")
    if [[ -n "${placeholders}" ]]; then
        echo "Refusing to deploy: ${env_file} still holds env.example's changeme placeholder for:" >&2
        sed 's/^/    /' <<<"${placeholders}" >&2
        echo "Set a real value for each (openssl rand -hex 32 makes one) and run this again." >&2
        exit 1
    fi
}
refuse_placeholder_secrets .env

# The backup folder (BACKUP_HOST_DIR) is never created here or by compose
# (create_host_path: false): a folder that is not there usually means its
# disk is not mounted, and creating it would put the backups back on the
# system disk, beside the database they protect. Checked before anything is
# pulled or started. An unset key is compose's own ${BACKUP_HOST_DIR:?} error.
refuse_missing_backup_folder() {
    local env_file="${1:-.env}" line value
    line=$(grep -E '^[[:space:]]*(export[[:space:]]+)?BACKUP_HOST_DIR[[:space:]]*=' "${env_file}" | tail -n 1 || true)
    [[ -n "${line}" ]] || return 0
    value="${line#*=}"
    value="${value%$'\r'}"
    if [[ "${value}" =~ ^\"(.*)\"$ || "${value}" =~ ^\'(.*)\'$ ]]; then
        value="${BASH_REMATCH[1]}"
    fi
    if [[ "${value}" != /* || ! -d "${value}" ]]; then
        echo "Refusing to deploy: BACKUP_HOST_DIR in ${env_file} is '${value}', which is not an existing" >&2
        echo "absolute folder. Nothing creates it, on purpose: create it once, as root, mode 0700, on a" >&2
        echo "disk other than the database's (sudo install -d -m 0700 ${value:-/data/backups/pressroom})," >&2
        echo "or mount the disk it lives on, then run this again." >&2
        exit 1
    fi
}
refuse_missing_backup_folder .env

# 0.8.5 to 0.16.6 ran Umami and listmonk from docker-compose.backoffice.yml.
# They live in the back-office suite now, and the image no longer carries the
# add-on's one-shots and backup scripts, so a host whose .env still selects
# it must cut over first. Stop before anything is pulled, started or written.
if grep -Eq '^COMPOSE_FILE=.*docker-compose\.backoffice\.yml' .env; then
    echo "Refusing to deploy: COMPOSE_FILE in .env still names docker-compose.backoffice.yml," >&2
    echo "the Umami and listmonk add-on this release no longer supports. Cut over to the" >&2
    echo "back-office suite first (wiki page SimpleAgilityBackOfficeSuite, \"Cutover\"), then" >&2
    echo "set COMPOSE_FILE=docker-compose.prod.yml. Nothing has changed." >&2
    exit 1
fi

# A .env from before 0.8.5 names no compose files; add the line, once, so
# that every `docker compose` on this host, ours and the operator's, sees the
# same files. .env decides, not a COMPOSE_FILE exported by the calling shell:
# that is exported here from .env's line.
if ! grep -q '^COMPOSE_FILE=' .env; then
    if [[ -s .env && -n "$(tail -c 1 .env)" ]]; then
        printf '\n' >> .env
    fi
    printf 'COMPOSE_FILE=%s\n' "${DEFAULT_COMPOSE_FILES}" >> .env
    echo "==> Added COMPOSE_FILE=${DEFAULT_COMPOSE_FILES} to .env (the compose files this host runs)."
fi
COMPOSE_FILE="$(sed -n 's/^COMPOSE_FILE=//p' .env | tail -n 1)"
export COMPOSE_FILE
IFS=: read -r -a compose_files <<<"${COMPOSE_FILE}"
for required in "${compose_files[@]}"; do
    if [[ ! -f "${required}" ]]; then
        echo "Missing ${required} in $(pwd), which COMPOSE_FILE in .env names." \
             "The release's compose files are attached to the GitHub Release." >&2
        exit 1
    fi
done


# ---- PostgreSQL major-version migration (see the header) ---------------------

PG_ROOT=/var/lib/postgresql
PG_MARKER="${PG_ROOT}/.pressroom-pg-migrating"

# The value .env gives KEY (the last assignment, quotes and CR stripped), or
# DEFAULT. Compose reads .env itself; the migration needs the same values for
# the temporary servers it starts.
env_value() {
    local key="$1" default="${2-}" line value
    line=$(grep -E "^[[:space:]]*(export[[:space:]]+)?${key}[[:space:]]*=" .env | tail -n 1 || true)
    if [[ -z "${line}" ]]; then
        printf '%s' "${default}"
        return 0
    fi
    value="${line#*=}"
    value="${value%$'\r'}"
    if [[ "${value}" =~ ^\"(.*)\"$ || "${value}" =~ ^\'(.*)\'$ ]]; then
        value="${BASH_REMATCH[1]}"
    fi
    printf '%s' "${value}"
}

# The postgres image the compose files pin (postgres:<major>[@digest]).
compose_postgres_image() {
    local f image
    for f in "${compose_files[@]}"; do
        image=$(sed -n -E "s/^[[:space:]]*image:[[:space:]]*[\"']?(postgres:[^[:space:]\"']+).*/\1/p" "${f}" | head -n 1)
        if [[ -n "${image}" ]]; then
            printf '%s' "${image}"
            return 0
        fi
    done
}

# Runs a shell snippet in a throwaway container with the data volume mounted.
pgm_vol_sh() {
    docker run --rm -v "${PGM_VOLUME}:${PG_ROOT}" --entrypoint sh "${PGM_IMAGE}" -c "$1" </dev/null
}

# Writes stdin to the backup folder as $1.tmp (not yet published), from a
# container: the folder is root's, mode 0700, and this may not be root.
pgm_backup_put() {
    docker run --rm -i -v "${PGM_BACKUP_DIR}:/backups" --entrypoint sh "${PGM_IMAGE}" -c \
        'umask 077; cat > "/backups/$1.tmp" && [ -s "/backups/$1.tmp" ] || { rm -f "/backups/$1.tmp"; exit 1; }' sh "$1"
}

# Publishes $1.tmp as $1 (a rename, in the same folder).
pgm_backup_publish() {
    docker run --rm -v "${PGM_BACKUP_DIR}:/backups" --entrypoint sh "${PGM_IMAGE}" -c \
        'mv "/backups/$1.tmp" "/backups/$1"' sh "$1" </dev/null
}

# Runs the verification query in a server (the exec command is the arguments).
# Row counts of every table, and every role's LOGIN flag and password hash.
pgm_verify_query() {
    "$@" sh -c 'psql -X -At -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
select 'rows ' || table_schema || '.' || table_name || ' ' ||
       (xpath('/row/c/text()', query_to_xml(format('select count(*) as c from %I.%I', table_schema, table_name), false, true, '')))[1]::text
  from information_schema.tables
 where table_type = 'BASE TABLE' and table_schema not in ('pg_catalog', 'information_schema');
select 'role ' || rolname || ' ' || rolcanlogin || ' ' || coalesce(rolpassword, '')
  from pg_authid where rolname !~ '^pg_';
SQL
}

pgm_fail() {
    echo "" >&2
    echo "PostgreSQL ${PGM_OLD:-?} to ${PGM_NEW} migration FAILED: $*" >&2
    docker rm -f "${PGM_NEW_CTR}" "${PGM_OLD_CTR}" </dev/null >/dev/null 2>&1 || true
    local t
    # (an empty array is an unbound variable under set -u on bash 3.2: guard it)
    for t in ${PGM_TMPS[@]+"${PGM_TMPS[@]}"}; do
        docker run --rm -v "${PGM_BACKUP_DIR}:/backups" --entrypoint sh "${PGM_IMAGE}" -c \
            'rm -f "/backups/$1.tmp"' sh "${t}" </dev/null >/dev/null 2>&1 || true
    done
    if (( PGM_BUILT )); then
        echo "==> Removing the half-built ${PGM_NEW} cluster (never the ${PGM_OLD} one)..." >&2
        if ! pgm_vol_sh "rm -rf ${PG_ROOT}/${PGM_NEW}; rm -f ${PG_MARKER}"; then
            echo "    could not remove it. The marker left in the volume makes the next deploy rebuild it, so" >&2
            echo "    this is safe; or remove ${PG_ROOT}/${PGM_NEW} by hand from a container on volume ${PGM_VOLUME}." >&2
        fi
    fi
    if (( PGM_TOUCHED )); then
        echo "The ${PGM_OLD} cluster (${PG_ROOT}/${PGM_OLD}/docker in volume ${PGM_VOLUME}) was not modified." >&2
        echo "To roll back, redeploy the previous release: upgrade.sh kept the replaced files as" >&2
        echo "docker-compose.prod.yml.bak-<stamp>, deploy.sh.bak-<stamp> and .env.bak-<stamp> (copy them back and" >&2
        echo "run ./deploy.sh), or run ./upgrade.sh <previous version>. Its PostgreSQL ${PGM_OLD} starts on the" >&2
        echo "untouched cluster. The services that write were stopped; that starts them again." >&2
        if (( PGM_DUMPED )); then
            echo "The pre-upgrade dumps are in ${PGM_BACKUP_DIR} (pressroom-preupgrade${PGM_OLD}-${PGM_STAMP}.dump and" >&2
            echo "pressroom-globals-preupgrade${PGM_OLD}-${PGM_STAMP}.sql)." >&2
        fi
    else
        echo "Nothing has been stopped or changed." >&2
    fi
    exit 1
}

migrate_postgres_major() {
    PGM_IMAGE=$(compose_postgres_image)
    [[ "${PGM_IMAGE}" =~ ^postgres:([0-9]+) ]] || return 0
    PGM_NEW="${BASH_REMATCH[1]}"
    PGM_OLD=""
    PGM_BUILT=0
    PGM_TOUCHED=0
    PGM_DUMPED=0
    PGM_TMPS=()
    PGM_BACKUP_DIR=""

    local cfg key listing line older=() has_new=0 marker=0
    cfg=$("${COMPOSE[@]}" config </dev/null 2>/dev/null) || cfg=""
    PGM_PROJECT=$(sed -n 's/^name: *//p' <<<"${cfg}" | head -n 1)
    if [[ -z "${PGM_PROJECT}" ]]; then
        PGM_PROJECT="${COMPOSE_PROJECT_NAME:-$(env_value COMPOSE_PROJECT_NAME "$(basename "$(pwd)")")}"
        PGM_PROJECT=$(printf '%s' "${PGM_PROJECT}" | tr '[:upper:]' '[:lower:]')
    fi
    key=$(awk '/^ *source: /{s=$2} /^ *target: \/var\/lib\/postgresql$/{print s; exit}' <<<"${cfg}")
    key="${key:-pressroom-pgdata}"
    PGM_VOLUME=$(docker volume ls -q --filter "label=com.docker.compose.project=${PGM_PROJECT}" \
        --filter "label=com.docker.compose.volume=${key}" </dev/null | head -n 1) || PGM_VOLUME=""
    [[ -n "${PGM_VOLUME}" ]] || return 0   # no data volume yet: a fresh install, nothing to migrate
    PGM_OLD_CTR="${PGM_PROJECT}-pgmigrate-old"
    PGM_NEW_CTR="${PGM_PROJECT}-pgmigrate-new"

    # Which majors have a cluster in the volume, and is an interrupted
    # migration's marker there? Read-only. A volume that cannot be read is not
    # a volume with nothing in it: stop.
    listing=$(docker run --rm -v "${PGM_VOLUME}:${PG_ROOT}:ro" --entrypoint sh "${PGM_IMAGE}" -c \
        'for f in /var/lib/postgresql/[0-9]*/docker/PG_VERSION; do [ -s "$f" ] || continue; d=${f#/var/lib/postgresql/}; echo "${d%%/*}"; done; [ -e /var/lib/postgresql/.pressroom-pg-migrating ] && echo MARKER; true' \
        </dev/null) || pgm_fail "could not read the data volume ${PGM_VOLUME}"
    while IFS= read -r line; do
        case "${line}" in
            MARKER) marker=1 ;;
            ''|*[!0-9]*) ;;
            *) if (( line == PGM_NEW )); then has_new=1; elif (( line < PGM_NEW )); then older+=("${line}"); fi ;;
        esac
    done <<<"${listing}"
    if (( ${#older[@]} == 0 )); then
        (( ! marker )) || pgm_fail "an interrupted migration's marker is in ${PGM_VOLUME}, but no older cluster is"
        return 0
    fi
    if (( has_new && ! marker )); then
        return 0
    fi
    PGM_OLD=$(printf '%s\n' "${older[@]}" | sort -n | tail -n 1)

    PGM_BACKUP_DIR=$(env_value BACKUP_HOST_DIR)
    [[ -n "${PGM_BACKUP_DIR}" ]] || pgm_fail "BACKUP_HOST_DIR is not set in .env: the pre-upgrade dumps need the backup folder"
    local pg_user pg_db pg_password
    pg_user=$(env_value POSTGRES_USER pressroom)
    pg_db=$(env_value POSTGRES_DB pressroom)
    pg_password=$(env_value POSTGRES_PASSWORD)
    [[ -n "${pg_password}" ]] || pgm_fail "POSTGRES_PASSWORD is not set in .env"

    PGM_STAMP=$(date -u +%Y%m%dT%H%M%SZ)
    local dump_name="pressroom-preupgrade${PGM_OLD}-${PGM_STAMP}.dump"
    local globals_name="pressroom-globals-preupgrade${PGM_OLD}-${PGM_STAMP}.sql"
    local verify_name="pressroom-preupgrade${PGM_OLD}-${PGM_STAMP}.verify.txt"
    local old_exec=() new_exec=(docker exec -i "${PGM_NEW_CTR}")

    echo "==> Migrating PostgreSQL ${PGM_OLD} to ${PGM_NEW} (dump and restore; the ${PGM_OLD} cluster stays as the rollback)..."
    if (( marker )); then
        echo "    An earlier migration was interrupted: the ${PGM_NEW} cluster is rebuilt from scratch."
    fi

    echo "==> Stopping every service that writes..."
    local services=()
    while IFS= read -r line; do
        [[ -z "${line}" ]] || services+=("${line}")
    done < <("${COMPOSE[@]}" config --services </dev/null | grep -vx postgres || true)
    PGM_TOUCHED=1
    if (( ${#services[@]} > 0 )); then
        "${COMPOSE[@]}" stop "${services[@]}" </dev/null || pgm_fail "could not stop ${services[*]}"
    fi

    echo "==> Dumping the ${PGM_OLD} cluster (roles and database) to ${PGM_BACKUP_DIR}..."
    local running_ctr running_major=""
    running_ctr=$("${COMPOSE[@]}" ps -q postgres </dev/null 2>/dev/null || true)
    if [[ -n "${running_ctr}" ]]; then
        running_major=$("${COMPOSE[@]}" exec -T postgres sh -c 'echo "$PG_MAJOR"' </dev/null 2>/dev/null | tr -d '\r' || true)
    fi
    local old_in_compose=0
    if [[ "${running_major}" == "${PGM_OLD}" ]]; then
        old_exec=("${COMPOSE[@]}" exec -T postgres)
        old_in_compose=1
    else
        # Not running (or a server of another major, which a refused start of
        # the new image can leave restarting): dump from a temporary server of
        # the old major on the volume.
        if [[ -n "${running_ctr}" ]]; then
            "${COMPOSE[@]}" stop postgres </dev/null || pgm_fail "could not stop the postgres service"
        fi
        echo "    The ${PGM_OLD} server is not running: starting a temporary postgres:${PGM_OLD} on the volume."
        docker rm -f "${PGM_OLD_CTR}" </dev/null >/dev/null 2>&1 || true
        POSTGRES_USER="${pg_user}" POSTGRES_DB="${pg_db}" POSTGRES_PASSWORD="${pg_password}" \
            docker run -d --rm --name "${PGM_OLD_CTR}" -e POSTGRES_USER -e POSTGRES_DB -e POSTGRES_PASSWORD \
            -v "${PGM_VOLUME}:${PG_ROOT}" "postgres:${PGM_OLD}" </dev/null >/dev/null \
            || pgm_fail "could not start a temporary postgres:${PGM_OLD}"
        old_exec=(docker exec -i "${PGM_OLD_CTR}")
        pgm_wait_ready "${PGM_OLD_CTR}" "${pg_user}" "${pg_db}" || pgm_fail "the temporary ${PGM_OLD} server did not become ready"
    fi

    "${old_exec[@]}" sh -c 'pg_dumpall --globals-only -U "$POSTGRES_USER"' </dev/null \
        | pgm_backup_put "${globals_name}" || pgm_fail "pg_dumpall --globals-only failed"
    PGM_TMPS+=("${globals_name}")
    docker run --rm -v "${PGM_BACKUP_DIR}:/backups:ro" --entrypoint grep "${PGM_IMAGE}" \
        -q "^CREATE ROLE ${pg_user};" "/backups/${globals_name}.tmp" </dev/null \
        || pgm_fail "the roles dump holds no CREATE ROLE ${pg_user}"
    "${old_exec[@]}" sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' </dev/null \
        | pgm_backup_put "${dump_name}" || pgm_fail "pg_dump failed"
    PGM_TMPS+=("${dump_name}")
    docker run --rm -v "${PGM_BACKUP_DIR}:/backups:ro" --entrypoint pg_restore "${PGM_IMAGE}" \
        -l "/backups/${dump_name}.tmp" </dev/null >/dev/null \
        || pgm_fail "pg_restore cannot read the dump just written"
    local old_verify
    old_verify=$(pgm_verify_query "${old_exec[@]}") || pgm_fail "could not count the ${PGM_OLD} cluster's rows"
    printf '%s\n' "${old_verify}" | pgm_backup_put "${verify_name}" || pgm_fail "could not record the row counts"
    PGM_TMPS+=("${verify_name}")
    local f
    for f in "${globals_name}" "${dump_name}" "${verify_name}"; do
        pgm_backup_publish "${f}" || pgm_fail "could not publish ${f}"
    done
    PGM_TMPS=()
    PGM_DUMPED=1
    echo "    ${dump_name}"
    echo "    ${globals_name}"
    echo "    ${verify_name}"

    echo "==> Stopping the ${PGM_OLD} server (its cluster stays in the volume, untouched)..."
    if (( old_in_compose )); then
        "${COMPOSE[@]}" stop postgres </dev/null || pgm_fail "could not stop the ${PGM_OLD} server"
    else
        docker stop -t 120 "${PGM_OLD_CTR}" </dev/null >/dev/null || pgm_fail "could not stop the temporary ${PGM_OLD} server"
    fi

    echo "==> Initialising the ${PGM_NEW} cluster (same POSTGRES_* settings; the ${PGM_OLD} cluster is not mounted)..."
    PGM_BUILT=1
    pgm_vol_sh "rm -rf ${PG_ROOT}/${PGM_NEW} && mkdir -p ${PG_ROOT}/${PGM_NEW} && : > ${PG_MARKER}" \
        || pgm_fail "could not prepare ${PG_ROOT}/${PGM_NEW}"
    # The new image refuses to initialise a cluster while it can see an older
    # one beside it, so the temporary server mounts only the new major's
    # subdirectory of the volume.
    docker rm -f "${PGM_NEW_CTR}" </dev/null >/dev/null 2>&1 || true
    POSTGRES_USER="${pg_user}" POSTGRES_DB="${pg_db}" POSTGRES_PASSWORD="${pg_password}" \
        docker run -d --rm --name "${PGM_NEW_CTR}" -e POSTGRES_USER -e POSTGRES_DB -e POSTGRES_PASSWORD \
        --mount "type=volume,src=${PGM_VOLUME},dst=${PG_ROOT}/${PGM_NEW},volume-subpath=${PGM_NEW}" \
        "${PGM_IMAGE}" </dev/null >/dev/null \
        || pgm_fail "could not start the new ${PGM_NEW} server"
    pgm_wait_ready "${PGM_NEW_CTR}" "${pg_user}" "${pg_db}" init \
        || pgm_fail "the new ${PGM_NEW} server did not initialise"

    echo "==> Restoring the roles (the bootstrap role ${pg_user} exists already: that one error is expected)..."
    local out errors
    out=$(docker run --rm -v "${PGM_BACKUP_DIR}:/backups:ro" --entrypoint cat "${PGM_IMAGE}" "/backups/${globals_name}" </dev/null \
        | "${new_exec[@]}" sh -c 'psql -X -v ON_ERROR_STOP=0 -U "$POSTGRES_USER" -d postgres' 2>&1) \
        || pgm_fail "could not restore the roles"
    errors=$(grep -F 'ERROR:' <<<"${out}" | grep -vF "ERROR:  role \"${pg_user}\" already exists" || true)
    if [[ -n "${errors}" ]]; then
        sed 's/^/    /' <<<"${errors}" >&2
        pgm_fail "restoring the roles failed (the lines above)"
    fi

    echo "==> Restoring the database ${pg_db}..."
    docker run --rm -v "${PGM_BACKUP_DIR}:/backups:ro" --entrypoint cat "${PGM_IMAGE}" "/backups/${dump_name}" </dev/null \
        | "${new_exec[@]}" sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --exit-on-error' \
        || pgm_fail "pg_restore failed"

    echo "==> Verifying the ${PGM_NEW} cluster against the ${PGM_OLD} one (every table's row count, every role's login and password hash)..."
    local new_verify old_rows new_rows old_roles new_roles
    new_verify=$(pgm_verify_query "${new_exec[@]}") || pgm_fail "could not count the ${PGM_NEW} cluster's rows"
    old_rows=$(grep '^rows ' <<<"${old_verify}" | LC_ALL=C sort || true)
    new_rows=$(grep '^rows ' <<<"${new_verify}" | LC_ALL=C sort || true)
    old_roles=$(grep '^role ' <<<"${old_verify}" | LC_ALL=C sort || true)
    new_roles=$(grep '^role ' <<<"${new_verify}" | LC_ALL=C sort || true)
    if [[ "${old_rows}" != "${new_rows}" ]]; then
        diff <(printf '%s\n' "${old_rows}") <(printf '%s\n' "${new_rows}") | sed 's/^/    /' >&2 || true
        pgm_fail "the row counts differ (< ${PGM_OLD}, > ${PGM_NEW}, above)"
    fi
    if [[ "${old_roles}" != "${new_roles}" ]]; then
        pgm_fail "the roles differ (a login flag or password hash did not survive)"
    fi
    echo "    $(grep -c '^rows ' <<<"${old_verify}" || true) tables and $(grep -c '^role ' <<<"${old_verify}" || true) roles match."

    echo "==> Stopping the temporary ${PGM_NEW} server..."
    docker stop -t 120 "${PGM_NEW_CTR}" </dev/null >/dev/null || pgm_fail "could not stop the temporary ${PGM_NEW} server cleanly"
    pgm_vol_sh "rm -f ${PG_MARKER}" || pgm_fail "could not remove the migration marker"
    PGM_BUILT=0
    echo "==> PostgreSQL ${PGM_NEW} holds the database. The ${PGM_OLD} cluster is left in the volume as the rollback"
    echo "    (${PG_ROOT}/${PGM_OLD}/docker); removing it is a manual step once ${PGM_NEW} has proven itself"
    echo "    (docker_deployment.md, \"Upgrading PostgreSQL across a major version\")."
}

# Waits for the server in container $1 to accept connections. With a fourth
# argument, a server still initialising counts as not ready: the entrypoint runs
# a temporary one first, and "init process complete" in the log marks its end.
pgm_wait_ready() {
    local ctr="$1" user="$2" db="$3" init="${4:-}" _ logs
    for _ in $(seq 1 90); do
        if [[ -n "${init}" ]]; then
            logs=$(docker logs "${ctr}" 2>&1 </dev/null) || return 1
            grep -q 'PostgreSQL init process complete' <<<"${logs}" || { sleep 2; continue; }
        fi
        if docker exec "${ctr}" pg_isready -q -U "${user}" -d "${db}" </dev/null >/dev/null 2>&1; then
            return 0
        fi
        sleep 2
    done
    return 1
}

if [[ "${PULL}" -eq 1 ]]; then
    echo "==> Pulling images..."
    if [[ "${MIGRATE_ONLY}" -eq 1 ]]; then
        "${COMPOSE[@]}" pull postgres
    else
        "${COMPOSE[@]}" pull
    fi
fi

migrate_postgres_major
if [[ "${MIGRATE_ONLY}" -eq 1 ]]; then
    exit 0
fi

echo "==> Starting the stack (compose orders provisioning before the app)..."
"${COMPOSE[@]}" up -d

echo "==> Waiting for the app to report healthy (up to 120s)..."
healthy=0
for _ in $(seq 1 60); do
    if "${COMPOSE[@]}" exec -T app curl -sf http://localhost:8090/actuator/health >/dev/null 2>&1; then
        healthy=1
        break
    fi
    sleep 2
done
if [[ "${healthy}" -ne 1 ]]; then
    echo "app did not become healthy within 120s. Check: ${COMPOSE[*]} logs provision app" >&2
    exit 1
fi
echo "    app healthy."

# A fresh install has no admin account, and there is no web page to make
# one (deliberately: see docker_deployment.md, "First run"). Point the
# operator at the tool rather than leave them at a login page they cannot
# pass. A failed check must never fail an otherwise good deploy.
echo "==> Checking for an admin account..."
admin_rc=0
# Captured, not streamed: on exit 3 the tool's own text repeats the create
# command that is printed below.
admin_out=$("${COMPOSE[@]}" run --rm -T admin status </dev/null 2>&1) || admin_rc=$?
case "${admin_rc}" in
    0) sed 's/^/    /' <<<"${admin_out}" ;;
    3)
        echo "    No admin account yet. Create the first one (it prompts for the password):"
        echo "      ${COMPOSE[*]} run --rm admin create --username NAME --email ADDRESS"
        ;;
    *)
        echo "    warning: could not check for an admin account (exit ${admin_rc});" \
             "try: ${COMPOSE[*]} run --rm admin status" >&2
        sed 's/^/    /' <<<"${admin_out}" >&2
        ;;
esac

# Release tags of this deploy's two images, older than the running release
# and the KEEP_PREVIOUS before it, go; then dangling images. What runs decides
# what stays, so a running image that is not a release tag (built here, or no
# answer) removes no release.
prune_images() {
    local running current repo image tags tag
    running=$("${COMPOSE[@]}" ps --format '{{.Image}}' app </dev/null 2>/dev/null) || running=""
    current="${running##*:}"
    if [[ -z "${running}" || "${running}" != *:* || ! "${current}" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
        echo "    warning: the app runs no release image (${running:-none}); no release removed." >&2
    else
        repo="${running%:*}"
        echo "==> Keeping ${current} and the ${KEEP_PREVIOUS} newest other releases; removing older ones..."
        for image in "${repo}" "${repo}-caddy"; do
            tags=$(docker image ls --format '{{.Tag}}' "${image}" </dev/null) || {
                echo "    warning: could not list the ${image} images; none removed." >&2
                continue
            }
            while IFS= read -r tag; do
                [[ -n "${tag}" ]] || continue
                if docker image rm "${image}:${tag}" </dev/null >/dev/null; then
                    echo "    removed ${image}:${tag}"
                else
                    echo "    warning: could not remove ${image}:${tag}; it stays." >&2
                fi
            done < <(grep -E '^[0-9]+\.[0-9]+\.[0-9]+$' <<<"${tags}" | grep -vxF "${current}" \
                     | sort -V | head -n "-${KEEP_PREVIOUS}")
        done
    fi
    echo "==> Pruning dangling images..."
    docker image prune -f </dev/null || echo "    warning: could not prune dangling images." >&2
}
if [[ "${PRUNE}" -eq 1 ]]; then
    prune_images
fi

echo "==> Deploy complete."
