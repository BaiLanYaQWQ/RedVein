#!/usr/bin/env bash
# RedVein 26.3 启动脚本
# 需要 Java 25+；首次启动会从 Mojang 下载 26.3 原版 jar 并打补丁到 versions/
#
# 内存可通过环境变量调整：MEMORY=8G ./start.sh
set -euo pipefail
cd "$(dirname "$0")"

MEMORY="${MEMORY:-4G}"
JAVA_BIN="${JAVA_BIN:-}"

if [[ -z "$JAVA_BIN" ]]; then
  if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]]; then
    JAVA_BIN="$JAVA_HOME/bin/java"
  else
    JAVA_BIN="$(command -v java || true)"
  fi
fi

if [[ -z "$JAVA_BIN" ]]; then
  echo "找不到 java，请安装 JDK 25 或设置 JAVA_BIN/JAVA_HOME" >&2
  exit 1
fi

# 版本检查：必须 Java 25+
JAVA_MAJOR="$("$JAVA_BIN" -version 2>&1 | awk -F '"' '/version/ {print $2}' | cut -d. -f1)"
if [[ "${JAVA_MAJOR:-0}" -lt 25 ]]; then
  echo "当前 Java 主版本为 ${JAVA_MAJOR:-未知}，RedVein 26.3 需要 Java 25 或更高" >&2
  exit 1
fi

exec "$JAVA_BIN" -Xms"$MEMORY" -Xmx"$MEMORY" \
  -XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 \
  -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:+AlwaysPreTouch \
  -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M \
  -XX:G1ReservePercent=20 -XX:G1HeapWastePercent=5 -XX:G1MixedGCCountTarget=4 \
  -XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90 \
  -XX:G1RSetUpdatingPauseTimePercent=5 -XX:SurvivorRatio=32 -XX:+PerfDisableSharedMem \
  -XX:MaxTenuringThreshold=1 -Dusing.aikars.flags=https://mcflags.emc.gs -Daikars.new.flags=true \
  -jar redvein-26.3.jar nogui
