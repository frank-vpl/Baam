#!/usr/bin/env bash
set -euo pipefail
if [[ ${EUID} -ne 0 ]]; then echo "Run with sudo: sudo bash scripts/install-offline.sh" >&2; exit 1; fi
baam_bundle_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
case $(uname -m) in x86_64) baam_arch=amd64;; aarch64|arm64) baam_arch=arm64;; *) echo "Unsupported architecture" >&2; exit 1;; esac
[[ $(uname -s) == Linux ]] || { echo "Linux is required" >&2; exit 1; }
(cd "$baam_bundle_dir" && sha256sum --check SHA256SUMS)
getent passwd baam >/dev/null || useradd --system --home-dir /var/lib/baam --shell /usr/sbin/nologin baam
install -d -m 0755 /opt/baam
install -d -m 0700 /etc/baam
install -d -o baam -g baam -m 0700 /var/lib/baam /var/lib/baam/media
if [[ -f /opt/baam/baam ]]; then cp -- /opt/baam/baam /opt/baam/baam.previous; fi
install -m 0755 "$baam_bundle_dir/bin/baam-linux-$baam_arch" /opt/baam/baam
write_env() { local baam_value=${2//\\/\\\\}; baam_value=${baam_value//\"/\\\"}; printf '%s="%s"\n' "$1" "$baam_value"; }
if [[ ! -f /etc/baam/baam.env ]]; then
 read -r -p "Database driver (postgres/mariadb) [postgres]: " baam_driver
 baam_driver=${baam_driver:-postgres}
 [[ $baam_driver == postgres || $baam_driver == mariadb ]] || { echo "Invalid driver" >&2; exit 1; }
 echo 'Database must already exist and be reachable. See docs/INSTALL.fa.md for DSN examples.'
 read -r -s -p "Database DSN: " baam_dsn
 printf '\n'
 [[ -n $baam_dsn ]] || { echo "DSN required" >&2; exit 1; }
 umask 077
 {
 write_env DB_DRIVER "$baam_driver"
 write_env DB_DSN "$baam_dsn"
 write_env MASTER_KEY "$(/opt/baam/baam keygen)"
 write_env STORAGE_DIR /var/lib/baam/media
 write_env LISTEN 127.0.0.1:8080
 write_env TRUST_PROXY true
 write_env FIREBASE_CREDENTIALS ''
 write_env FIREBASE_PROJECT ''
 } > /etc/baam/baam.env
 unset baam_dsn
 chmod 0600 /etc/baam/baam.env
fi
/opt/baam/baam --env-file /etc/baam/baam.env migrate
read -r -p "Create an administrator now? (y/N): " baam_create_admin
if [[ $baam_create_admin == y || $baam_create_admin == Y ]]; then
 read -r -p 'Admin email: ' baam_admin_email
 read -r -p 'Admin username: ' baam_admin_username
 read -r -p 'Admin display name: ' baam_admin_name
 read -r -s -p 'Admin password (10+ characters): ' baam_admin_password
 printf '\n'
 printf '%s\n' "$baam_admin_password" | /opt/baam/baam --env-file /etc/baam/baam.env admin --email "$baam_admin_email" --username "$baam_admin_username" --name "$baam_admin_name"
 unset baam_admin_password
fi
install -m 0644 "$baam_bundle_dir/deploy/baam.service" /etc/systemd/system/baam.service
systemctl daemon-reload
systemctl enable --now baam
systemctl restart baam
printf '%s\n' 'Backend installed. Nginx/TLS are configured manually; see docs/INSTALL.fa.md.'
