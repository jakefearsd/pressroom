#!/usr/bin/env bash
# Install the off-host copy of Pressroom's backups (SA-43) on both hosts,
# from this checkout, then run it once to prove the pair.
#
# Usage:
#   bin/install-backup-copy.sh [--sender docker1] [--receiver docker2]
#                              [--receiver-addr docker2.lan]
#
#   --sender         the host holding the backups (BACKUP_HOST_DIR)
#   --receiver       the host that keeps the copies, as this machine reaches it
#   --receiver-addr  the receiver as the SENDER reaches it (its known_hosts
#                    entry and rsync target)
#
# Copies deploy/backup's three files to each host, then runs, with sudo (it
# asks for your password on each host, so run it in a terminal):
#   1. install-backup-copy.sh sender on the sender (makes the job's key)
#   2. install-backup-copy.sh receiver on the receiver, accepting that key
#      from the sender's address, for your login there
#   3. pressroom-backup-copy once on the sender
# Each step stops the script on failure. Re-running is safe: the key, the
# pinned host key and the folders are kept; the authorized_keys line is
# replaced, not added again.
set -euo pipefail

SENDER=docker1
RECEIVER=docker2
RECEIVER_ADDR=""
usage() { awk '/^#!/{next} !/^#/{exit} {sub(/^# ?/,""); print}' "$0"; }
while [[ $# -gt 0 ]]; do
    case "$1" in
        --sender) SENDER="${2:?}"; shift ;;
        --receiver) RECEIVER="${2:?}"; shift ;;
        --receiver-addr) RECEIVER_ADDR="${2:?}"; shift ;;
        -h|--help) usage; exit 0 ;;
        *) usage >&2; exit 2 ;;
    esac
    shift
done
RECEIVER_ADDR="${RECEIVER_ADDR:-${RECEIVER}.lan}"

HERE="$(cd "$(dirname "$0")/.." && pwd)/deploy/backup"
STAGE=/tmp/pressroom-backup-copy-install
FILES=("${HERE}/install-backup-copy.sh" "${HERE}/pressroom-backup-copy" "${HERE}/pressroom-backup-receive")

for host in "${SENDER}" "${RECEIVER}"; do
    ssh "${host}" "rm -rf ${STAGE} && mkdir -m 0700 ${STAGE}"
    scp -q "${FILES[@]}" "${host}:${STAGE}/"
done

receiving_user=$(ssh "${RECEIVER}" id -un)
receiving_home=$(ssh "${RECEIVER}" printenv HOME)
sender_ip=$(ssh "${SENDER}" "hostname -I | awk '{print \$1}'")
remote="${receiving_user}@${RECEIVER_ADDR}"

echo "==> ${SENDER}: installing the sender (sudo)..."
ssh -t "${SENDER}" sudo bash "${STAGE}/install-backup-copy.sh" sender --remote "${remote}"

pubkey=$(ssh "${SENDER}" cat /etc/pressroom-backup-copy.pub)
echo "==> ${RECEIVER}: installing the receiver (sudo)..."
ssh -t "${RECEIVER}" sudo bash "${STAGE}/install-backup-copy.sh" receiver \
    --user "${receiving_user}" --home "${receiving_home}" --from "${sender_ip}" --pubkey "$(printf '%q' "${pubkey}")"

echo "==> ${SENDER}: the first copy (sudo)..."
ssh -t "${SENDER}" sudo env "PRESSROOM_BACKUP_COPY_REMOTE=${remote}" /usr/local/sbin/pressroom-backup-copy

for host in "${SENDER}" "${RECEIVER}"; do
    ssh "${host}" "rm -rf ${STAGE}"
done
echo "==> Done. ${SENDER} copies its backups to ${remote} hourly (/etc/cron.d/pressroom-backup-copy)."
