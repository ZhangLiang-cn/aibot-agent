#!/bin/sh
# Portable Linux package, including UOS evaluation. Keep Chromium namespace isolation.
set -eu
root="$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)"
if [ "$(id -u)" = 0 ]; then
  printf '%s\n' '请在普通桌面账户打开 AIBOT Agent，不要以 root 运行。' >&2
  exit 1
fi
if [ "$(uname -m)" != x86_64 ]; then
  printf '%s\n' '此 Linux 候选包仅支持 x86_64。' >&2
  exit 1
fi
if [ ! -x "$root/aibot-agent-desktop" ]; then
  printf '%s\n' '安装文件不完整，请完整解压整个目录。' >&2
  exit 1
fi
if command -v unshare >/dev/null 2>&1 && ! unshare -Ur true >/dev/null 2>&1; then
  printf '%s\n' '系统不允许用户命名空间，请联系管理员检查 Chromium 沙箱运行条件。' >&2
  exit 1
fi
exec "$root/aibot-agent-desktop" --disable-setuid-sandbox "$@"
