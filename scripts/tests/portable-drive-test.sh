#!/usr/bin/env bash
# Disposable QEMU guest only. Two blank 1 GiB USB ext4 disks, serials CE15A/B.
# Pass the path of a CE14 export larger than 2 MiB on the guest system disk.
set -euo pipefail
umask 077
tool=$(realpath "$(dirname "$0")/../portable-snapshot.py")
source_file=$(realpath "${1:?staged encrypted snapshot}")
[[ $(stat -c %s "$source_file") -gt 2097152 ]]
disk() {
    lsblk -dnpo NAME,TRAN,SERIAL,SIZE -b | awk -v serial="$1" '$2=="usb" && $3==serial && $4==1073741824 {print $1}'
}
target=$(disk CE15B)
other=$(disk CE15A)
[[ -b $target && -b $other && $target != "$other" ]]
uuid=$(blkid -s UUID -o value "$target")
base=$(mktemp -d /mnt/ce15.XXXXXX)
first=$base/first
second=$base/second
mkdir "$first" "$second"
cleanup() {
    for dir in "$first" "$second"; do
        if mountpoint -q "$dir"; then umount "$dir"; fi
    done
    rm -f "$base/log"
    rmdir "$first" "$second" "$base"
}
trap cleanup EXIT
run() { python3 "$tool" drive "$source_file" "$uuid"; }
reject() {
    if run >"$base/log" 2>&1 || grep -q 'Safe to unplug' "$base/log"; then
        cat "$base/log"; exit 1
    fi
    grep -F "$1" "$base/log"
}
digest=$(sha256sum "$source_file" | cut -d' ' -f1)
name=autark-$digest.tar.age
partial=.$name.partial
mount "$target" "$first"
[[ -z $(find "$first" -mindepth 1 ! -name lost+found -print -quit) ]]
fallocate -l 600M "$first/.autark-space.tar.age.partial"
reject "512 MiB"
rm "$first/.autark-space.tar.age.partial"
# Interrupt the actual rsync writer after 1 MiB.
(ulimit -c 0; ulimit -f 1024; reject "rsync")
[[ -s "$first/$partial" && ! -e "$first/$name" ]]
inode=$(stat -c %i "$first/$partial")
stat -c 'Interrupted after %s bytes' "$first/$partial"
umount "$first"
mount -o ro "$other" "$first"
reject "Mount the selected drive"
umount "$first"
mount "$target" "$second"
# An open working directory must prevent the success message, even after copying.
(cd "$second"; reject "busy")
[[ $(stat -c %i "$second/$name") == "$inode" ]]
cmp "$source_file" "$second/$name"
printf x >> "$second/$name"
reject "failed verification"
truncate -s "$(stat -c %s "$source_file")" "$second/$name"
cmp "$source_file" "$second/$name"
run
! mountpoint -q "$second"
udevadm settle
[[ ! -b $target && -b $other ]]
echo "Portable drive checks passed."
