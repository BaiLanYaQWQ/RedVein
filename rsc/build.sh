#!/usr/bin/env bash
# RedVein 26.3 构建脚本（在本目录 Leaves26.3/ 下执行）
#   ./build.sh            打补丁 + 编译，产出复制到 server/
#   ./build.sh patches    只打补丁（applyAllPatches）
#   ./build.sh clean      清理构建产物
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/source"
export GRADLE_USER_HOME="$HERE/gradle-home"
export GRADLE_OPTS="${GRADLE_OPTS:--Xmx4G}"

JAVA_HOME_CANDIDATE=/usr/lib/jvm/java-25-openjdk
if [[ -d "$JAVA_HOME_CANDIDATE" ]]; then
  export JAVA_HOME="$JAVA_HOME_CANDIDATE"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

cd "$SRC"

case "${1:-all}" in
  patches)
    ./gradlew applyAllPatches
    ;;
  clean)
    ./gradlew clean
    ;;
  all)
    if [[ ! -d "$SRC/paper-api" ]]; then
      echo ">> 首次构建，先应用补丁"
      ./gradlew applyAllPatches
    fi
    ./gradlew :leaves-server:createBundlerJar :leaves-server:createLeavesclipJar
    cp -f "$SRC/leaves-server/build/libs/redvein-leavesclip-26.3-R0.1-SNAPSHOT.jar" "$HERE/server/redvein-26.3.jar"
    cp -f "$SRC/leaves-server/build/libs/redvein-bundler-26.3-R0.1-SNAPSHOT.jar" "$HERE/server/redvein-26.3-bundler.jar"
    echo ">> 已更新 $HERE/server/redvein-26.3.jar"
    ;;
  *)
    echo "用法: $0 [all|patches|clean]" >&2
    exit 1
    ;;
esac
