#!/usr/bin/env bash
# Install the off-host copy of Pressroom's backups (SA-43) from this
# repository, so nothing on either host is hand-made. Run as root, on each
# host, from a copy of deploy/backup (bin/install-backup-copy.sh does both).
#
#   install-backup-copy.sh sender --remote USER@HOST
#       [--backup-dir /data/backups/pressroom] [--mount /data]
#     On the host that holds the backups (docker1):
#       - refuses unless --mount is a mounted filesystem
#       - creates --backup-dir once (root, 0700: the dumps hold password
#         hashes), the folder BACKUP_HOST_DIR names in .env
#       - installs /usr/local/sbin/pressroom-backup-copy
#       - makes root's key for this one job, /root/.ssh/pressroom-backup-copy
#         (kept if it exists), and puts its public half in
#         /etc/pressroom-backup-copy.pub
#       - pins the receiving host's ed25519 key in
#         /root/.ssh/pressroom-backup-copy.known_hosts (kept if it exists)
#       - writes /etc/cron.d/pressroom-backup-copy: hourly, as root, into
#         syslog (tag pressroom-backup-copy)
#
#   install-backup-copy.sh receiver --user USER --home HOME --from IP
#       --pubkey "ssh-ed25519 ..." [--dest /data/backups/pressroom]
#       [--mount /data] [--keep-days 90]
#     On the host that keeps the copies (docker2):
#       - refuses unless --mount is a mounted filesystem, rrsync is
#         installed, and the key is one ed25519 public key line
#       - installs /usr/local/sbin/pressroom-backup-receive
#       - creates --dest (USER's, 0700)
#       - gives USER's authorized_keys one line for that key: from IP only,
#         restricted, forced to pressroom-backup-receive (replacing an earlier
#         line for the same key)
#
# PRESSROOM_INSTALL_ROOT (tests only) puts every written path under a folder
# and skips the root check and chown.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
PREFIX="${PRESSROOM_INSTALL_ROOT:-}"

usage() { awk '/^#!/{next} !/^#/{exit} {sub(/^# ?/,""); print}' "$0"; }
refuse() { echo "Refusing: $*" >&2; exit 1; }
as_root() { [[ -n "${PREFIX}" ]] || "$@"; }

MODE="${1:-}"
[[ "${MODE}" == sender || "${MODE}" == receiver ]] || { usage >&2; exit 2; }
shift
REMOTE="" BACKUP_DIR=/data/backups/pressroom MOUNT=/data
USER_NAME="" HOME_DIR="" FROM="" PUBKEY="" DEST=/data/backups/pressroom KEEP_DAYS=90
while [[ $# -gt 0 ]]; do
    case "$1" in
        --remote) REMOTE="${2:?}"; shift ;;
        --backup-dir) BACKUP_DIR="${2:?}"; shift ;;
        --mount) MOUNT="${2:?}"; shift ;;
        --user) USER_NAME="${2:?}"; shift ;;
        --home) HOME_DIR="${2:?}"; shift ;;
        --from) FROM="${2:?}"; shift ;;
        --pubkey) PUBKEY="${2-}"; shift ;;
        --dest) DEST="${2:?}"; shift ;;
        --keep-days) KEEP_DAYS="${2:?}"; shift ;;
        -h|--help) usage; exit 0 ;;
        *) usage >&2; exit 2 ;;
    esac
    shift
done

[[ -n "${PREFIX}" || "$(id -u)" -eq 0 ]] || refuse "run this as root (sudo)."
mountpoint -q "${MOUNT}" || refuse "${MOUNT} is not a mounted filesystem; nothing installed."

if [[ "${MODE}" == sender ]]; then
    [[ "${REMOTE}" =~ ^[a-z_][a-z0-9_-]*@[A-Za-z0-9.-]+$ ]] || refuse "--remote must be user@host, got '${REMOTE}'."
    [[ "${BACKUP_DIR}" == /* ]] || refuse "--backup-dir must be absolute."
    host="${REMOTE#*@}"
    folder="${PREFIX}${BACKUP_DIR}"
    if [[ ! -d "${folder}" ]]; then
        install -d -m 0700 "${folder}"
        as_root chown root:root "${folder}"
        echo "==> Created ${BACKUP_DIR} (root, 0700)."
    fi
    chmod 0700 "${folder}"
    install -d -m 0755 "${PREFIX}/usr/local/sbin" "${PREFIX}/etc/cron.d"
    install -m 0755 "${HERE}/pressroom-backup-copy" "${PREFIX}/usr/local/sbin/pressroom-backup-copy"
    install -d -m 0700 "${PREFIX}/root/.ssh"
    key="${PREFIX}/root/.ssh/pressroom-backup-copy"
    if [[ ! -f "${key}" ]]; then
        ssh-keygen -q -t ed25519 -N "" -C "pressroom-backup-copy@$(hostname)" -f "${key}"
        echo "==> Made the key /root/.ssh/pressroom-backup-copy."
    fi
    install -m 0644 "${key}.pub" "${PREFIX}/etc/pressroom-backup-copy.pub"
    known="${PREFIX}/root/.ssh/pressroom-backup-copy.known_hosts"
    if [[ ! -s "${known}" ]]; then
        scanned=$(ssh-keyscan -t ed25519 "${host}" 2>/dev/null)
        [[ -n "${scanned}" ]] || refuse "could not read ${host}'s ssh host key."
        printf '%s\n' "${scanned}" > "${known}"
        chmod 0600 "${known}"
        echo "==> Pinned ${host}'s host key: check it against the host's own (ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub there):"
        ssh-keygen -lf "${known}" 2>/dev/null || cat "${known}"
    fi
    cat > "${PREFIX}/etc/cron.d/pressroom-backup-copy" <<CRON
# Installed by deploy/backup/install-backup-copy.sh (Pressroom repository); SA-43.
# Hourly: a day's backup (BACKUP_HOUR, UTC) leaves within the hour, and a missed run is retried.
SHELL=/bin/bash
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
PRESSROOM_BACKUP_COPY_REMOTE=${REMOTE}
PRESSROOM_BACKUP_COPY_SRC=${BACKUP_DIR}
PRESSROOM_BACKUP_COPY_MOUNT=${MOUNT}
40 * * * * root /usr/local/sbin/pressroom-backup-copy 2>&1 | logger -t pressroom-backup-copy
CRON
    chmod 0644 "${PREFIX}/etc/cron.d/pressroom-backup-copy"
    echo "==> Installed. The receiving host must accept this key (install-backup-copy.sh receiver --pubkey):"
    cat "${PREFIX}/etc/pressroom-backup-copy.pub"
    exit 0
fi

# ---- receiver ----
[[ "${USER_NAME}" =~ ^[a-z_][a-z0-9_-]*$ ]] || refuse "--user must be a user name."
[[ "${HOME_DIR}" == /* ]] || refuse "--home must be the user's absolute home folder."
[[ "${FROM}" =~ ^[0-9A-Fa-f.:]+$ ]] || refuse "--from must be the sending host's address."
[[ "${DEST}" == /* ]] || refuse "--dest must be absolute."
[[ "${KEEP_DAYS}" =~ ^[0-9]+$ ]] || refuse "--keep-days must be a number."
[[ "${PUBKEY}" != *$'\n'* && "${PUBKEY}" =~ ^ssh-ed25519\ [A-Za-z0-9+/=]+(\ [^[:space:]]+)?$ ]] \
    || refuse "--pubkey must be one ssh-ed25519 public key line (the sender's /etc/pressroom-backup-copy.pub)."
command -v rrsync >/dev/null || refuse "rrsync is not installed (it ships with rsync 3.2.4 and later)."
blob=$(awk '{print $2}' <<<"${PUBKEY}")

install -d -m 0755 "${PREFIX}/usr/local/sbin"
install -m 0755 "${HERE}/pressroom-backup-receive" "${PREFIX}/usr/local/sbin/pressroom-backup-receive"
folder="${PREFIX}${DEST}"
install -d -m 0700 "${folder}"
chmod 0700 "${folder}"
as_root chown "${USER_NAME}:${USER_NAME}" "${folder}"

ssh_dir="${PREFIX}${HOME_DIR}/.ssh"
keys="${ssh_dir}/authorized_keys"
install -d -m 0700 "${ssh_dir}"
touch "${keys}"
line="restrict,from=\"${FROM}\",command=\"/usr/local/sbin/pressroom-backup-receive ${MOUNT} ${DEST} ${KEEP_DAYS}\" ${PUBKEY}"
tmp=$(mktemp "${ssh_dir}/.authorized_keys.XXXXXX")
awk -v blob="${blob}" '{ for (i = 1; i <= NF; i++) if ($i == blob) next; print }' "${keys}" > "${tmp}"
printf '%s\n' "${line}" >> "${tmp}"
chmod 0600 "${tmp}"
mv -f "${tmp}" "${keys}"
as_root chown "${USER_NAME}:${USER_NAME}" "${ssh_dir}" "${keys}"
echo "==> Installed. ${USER_NAME}@$(hostname) accepts that key from ${FROM} for pressroom-backup-receive only."
