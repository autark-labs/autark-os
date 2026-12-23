# Fixed input to a transient systemd unit. Never interpolate request data here.
set -eu
export DEBIAN_FRONTEND=noninteractive
. /etc/os-release
case "$ID:$VERSION_CODENAME" in
  debian:bookworm|debian:trixie|raspbian:bookworm|raspbian:trixie|ubuntu:jammy|ubuntu:noble) ;;
  *) exit 42 ;;
esac

# Scope trust to this repository. Refuse to overwrite custom package sources.
key=/usr/share/keyrings/tailscale-archive-keyring.gpg
source_file=/etc/apt/sources.list.d/tailscale.list
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
curl --fail --silent --show-error --max-time 45 --proto '=https' \
  "https://pkgs.tailscale.com/stable/$ID/$VERSION_CODENAME.noarmor.gpg" -o "$work/key"
echo "3e03dacf222698c60b8e2f990b809ca1b3e104de127767864284e6c228f1fb39  $work/key" | sha256sum -c -
echo "deb [signed-by=$key] https://pkgs.tailscale.com/stable/$ID $VERSION_CODENAME main" > "$work/source"
if [ -e "$source_file" ]; then
  grep '^deb ' "$source_file" | cmp - "$work/source"
fi
if [ -e "$key" ]; then
  cmp "$key" "$work/key"
else
  install -m 0644 "$work/key" "$key"
fi
if [ ! -e "$source_file" ]; then
  install -m 0644 "$work/source" "$source_file"
fi
apt-get -o APT::Get::List-Cleanup=false -o Dir::Etc::sourcelist="$source_file" -o Dir::Etc::sourceparts=- -o APT::Update::Error-Mode=any update
apt-get -o DPkg::Lock::Timeout=60 --no-remove --no-install-recommends -y install tailscale
