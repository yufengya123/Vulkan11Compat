#!/usr/bin/env bash
# 发布脚本：编译 -> 输出到 dist/ -> 打印字节数与 md5 -> 追加 CHANGELOG.md
#
# 用法:
#   bash release.sh 1.0 "本次改动说明"
#
# 依赖 build.sh 所需的环境变量。
set -u
VER="${1:?需要版本号，例如 1.0}"
NOTE="${2:-}"
cd "$(dirname "$0")" || exit 1

OUT="build-out/Vulkan11Compat-${VER}.jar"
VK_OUT="$OUT" bash build.sh || exit 1

mkdir -p dist
rm -f "dist/Vulkan11Compat-${VER}.jar"
cp "$OUT" "dist/Vulkan11Compat-${VER}.jar" || exit 1

MD5=$(md5sum "dist/Vulkan11Compat-${VER}.jar" | cut -d' ' -f1)
SIZE=$(stat -c %s "dist/Vulkan11Compat-${VER}.jar")
printf '%s\n' "- $(date '+%Y-%m-%d %H:%M')  v${VER}  ${SIZE}B  md5=${MD5}  ${NOTE}" >> CHANGELOG.md

echo "== released =="
echo "dist/Vulkan11Compat-${VER}.jar  ${SIZE}B  md5=${MD5}"