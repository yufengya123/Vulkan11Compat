#!/usr/bin/env bash
# Vulkan11Compat 构建脚本（无 Gradle，直接 javac + jar）
#
# 用法:
#   bash build.sh
#
# 必需的环境变量（见 README「构建」一节）:
#   VK_JDK_HOME    JDK 25 的 bin 目录，例如 /usr/lib/jvm/jdk-25/bin
#   VK_MC_JAR      26.3 版本 jar
#   VK_MIXIN_JAR   sponge-mixin 的 jar
#   VK_LOADER_JAR  fabric-loader 的 jar
#   VK_LIBS_DIR    .minecraft/libraries 目录（整个目录拼进 classpath）
#   VK_LWJGL_DIR   含 lwjgl-3.4.3.jar / lwjgl-vulkan-3.4.3.jar / slf4j-api-2.0.16.jar 的目录
#
# 可选:
#   VK_OUT         产物路径，默认 build-out/Vulkan11Compat-0.1.0.jar
#   VK_EXTRA_JARS  额外 jar，冒号分隔
set -u
cd "$(dirname "$0")" || exit 1

: "${VK_JDK_HOME:?需要 VK_JDK_HOME（JDK 25 的 bin 目录）}"
: "${VK_MC_JAR:?需要 VK_MC_JAR（26.3 版本 jar）}"
: "${VK_LIBS_DIR:?需要 VK_LIBS_DIR（.minecraft/libraries）}"
: "${VK_LWJGL_DIR:?需要 VK_LWJGL_DIR（LWJGL 3.4.3 所在目录）}"
VK_MIXIN_JAR="${VK_MIXIN_JAR:-}"
VK_LOADER_JAR="${VK_LOADER_JAR:-}"
VK_OUT="${VK_OUT:-build-out/Vulkan11Compat-0.1.0.jar}"
VK_EXTRA_JARS="${VK_EXTRA_JARS:-}"

LIBS=$(find "$VK_LIBS_DIR" -name '*.jar' | tr '\n' ':')
LWJGL="$VK_LWJGL_DIR/lwjgl-3.4.3.jar:$VK_LWJGL_DIR/lwjgl-vulkan-3.4.3.jar:$VK_LWJGL_DIR/slf4j-api-2.0.16.jar"

CP="$VK_MC_JAR:$LIBS$LWJGL"
[ -n "$VK_MIXIN_JAR" ] && CP="$CP:$VK_MIXIN_JAR"
[ -n "$VK_LOADER_JAR" ] && CP="$CP:$VK_LOADER_JAR"
[ -n "$VK_EXTRA_JARS" ] && CP="$CP:$VK_EXTRA_JARS"
[ -d prebuilt ] && CP="$CP:$PWD/prebuilt"

echo "== javac =="
rm -rf out build
mkdir -p out
"$VK_JDK_HOME/javac" -nowarn -encoding UTF-8 -cp "$CP" -d out \
    $(find src/main/java -name '*.java') || exit 1

echo "== pack =="
mkdir -p build
cp -r out/* build/
[ -d prebuilt ] && cp -r prebuilt/* build/
cp -r src/main/resources/* build/

mkdir -p "$(dirname "$VK_OUT")"
"$VK_JDK_HOME/jar" --create --file "$VK_OUT" -C build .
echo "built: $VK_OUT  $(stat -c %s "$VK_OUT")B"