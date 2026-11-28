#!/usr/bin/env bash
# Install the application-side deployment gateway on the rebuilt host.
set -euo pipefail
umask 077
if [[ $EUID != 0 || $(hostname) != seulgae-lab || $# != 1 || ! -t 0 ]]; then
  echo 'Run interactively with sudo on seulgae-lab and pass the Actions public key file' >&2
  exit 2
fi
public_key=$(cat -- "$1")
read -r key_type key_data _ <<< "$public_key"
if [[ $public_key == *$'\n'* || $key_type != ssh-ed25519 || ! $key_data =~ ^[A-Za-z0-9+/]+={0,2}$ ]]; then
  echo 'Expected one ED25519 public key' >&2
  exit 2
fi
app=/opt/seulgae-lab/apps/seulgae-tech-lab
install -d -o root -g root -m 0755 "$app"
install -d -o root -g root -m 0700 "$app/secrets"
if [[ ! -d "$app/control/.git" ]]; then
  git clone --branch main --single-branch https://github.com/seulgae/seulgae-tech-lab.git "$app/control"
else
  git -C "$app/control" pull --ff-only origin main
fi
source_dir="$app/control/deploy"
if [[ ! -f "$source_dir/apply-release.sh" ]]; then
  echo 'The approved release code must be on main before host setup' >&2
  exit 2
fi
if [[ ! -e "$app/.env" ]]; then
  install -m 0600 "$source_dir/production.env.example" "$app/.env"
fi
save_secret() {
  local name=$1 mode=$2 group=$3 value
  local target="$app/secrets/$name"
  if [[ -e "$target" || -L "$target" ]]; then
    return
  fi
  IFS= read -rsp "Production $name: " value
  printf '\n'
  if [[ -z "$value" ]]; then
    echo 'A nonempty production credential is required' >&2
    exit 2
  fi
  printf '%s' "$value" > "$target"
  chown root:"$group" "$target"
  chmod "$mode" "$target"
}
save_secret stlab_app.password 0440 10001
save_secret stlab_migrator.password 0400 root
if ! id stlab-deploy >/dev/null 2>&1; then
  useradd --create-home --shell /bin/bash stlab-deploy
fi
if id -nG stlab-deploy | grep -Eq '(^| )(docker|sudo|admin)( |$)'; then
  echo 'The deployment account already has unexpected privileges' >&2
  exit 2
fi
home=$(getent passwd stlab-deploy | cut -d: -f6)
if [[ "$home" != /home/stlab-deploy || -L "$home" || -L "$home/.ssh" ]]; then
  echo 'Unexpected deployment account home' >&2
  exit 2
fi
chown root:root "$home"
chmod 0755 "$home"
install -d -o root -g root -m 0755 "$home/.ssh"
if [[ -e "$home/.ssh/authorized_keys" || -L "$home/.ssh/authorized_keys" ]]; then
  grep -Fqx "restrict,command=\"/usr/local/sbin/stlab-ssh-deploy\" $key_type $key_data" "$home/.ssh/authorized_keys" ||
    { echo 'Deployment authorized_keys already contains a different key' >&2; exit 2; }
else
  printf '%s\n' "restrict,command=\"/usr/local/sbin/stlab-ssh-deploy\" $key_type $key_data" > "$home/.ssh/authorized_keys"
  chmod 0644 "$home/.ssh/authorized_keys"
fi
install -m 0755 "$source_dir/ssh-deploy-gateway.sh" /usr/local/sbin/stlab-ssh-deploy
install -m 0755 "$source_dir/apply-release.sh" /usr/local/sbin/stlab-apply-release
sudo_rule=$(mktemp)
trap 'rm -f "$sudo_rule"' EXIT
printf '%s\n' 'stlab-deploy ALL=(root) NOPASSWD: /usr/local/sbin/stlab-apply-release' > "$sudo_rule"
visudo -cf "$sudo_rule"
if [[ -e /etc/sudoers.d/stlab-deploy ]] && ! cmp -s /etc/sudoers.d/stlab-deploy "$sudo_rule"; then
  echo 'Existing stlab-deploy sudoers rule differs; inspect before changes' >&2
  exit 2
fi
install -m 0440 "$sudo_rule" /etc/sudoers.d/stlab-deploy
visudo -c
echo 'Production application directories and restricted SSH gateway are ready'
