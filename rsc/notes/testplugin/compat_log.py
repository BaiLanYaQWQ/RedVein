"""Loopback-only tests for a disposable, offline flat test server.

Run at the workspace root with the same CarpetTester OP and protocol defaults as batch2wire.py.
For logs, choose a whitelisted non-OP who has not joined this process, for example COMPAT_LOG_GUEST=CarpetOther.
    python3 notes/testplugin/compat_log.py PORT CarpetTester logs
    python3 notes/testplugin/compat_log.py PORT CarpetTester tick
    python3 notes/testplugin/compat_log.py PORT CarpetTester tis
With enableHiddenFunction=true before startup, run path to verify registration and unsubscribe packets.
Set COMPAT_LOG_PATH_BOT=PathProbe for a full run including a temporary bot on unobstructed flat ground.
    python3 notes/testplugin/compat_log.py PORT CarpetTester path
"""
import io
import math
import os
import re
import runpy
import struct
import subprocess
import sys
import time
from pathlib import Path

port, name, mode = int(sys.argv[1]), sys.argv[2], sys.argv[3]
assert port != 25565 and (name == "CarpetTester" or mode == "defaults")
assert mode in ("logs", "tick", "tis", "defaults", "path")
sys.argv[3] = "_compat_helpers"
mc = runpy.run_path(str(Path(__file__).with_name("batch2wire.py")))
sys.argv[3] = mode
ids, send, recv = mc["ids"], mc["send"], mc["recv"]
read, string, utf = mc["read"], mc["string"], mc["utf"]
chat, complete = mc["chat"], mc["complete"]


def packets(seconds=8):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        key, data = recv()
        if key == ids["CLIENTBOUND_DISCONNECT"]:
            raise ValueError(data.read(350))
        if key == ids["CLIENTBOUND_KEEP_ALIVE"]:
            send(ids["SERVERBOUND_KEEP_ALIVE"], data.read())
        elif key == ids["CLIENTBOUND_SYSTEM_CHAT"]:
            yield "chat", data.read()
        elif key == ids["CLIENTBOUND_TAB_LIST"]:
            yield "tab", data.read()
        elif key == ids["CLIENTBOUND_CUSTOM_PAYLOAD"]:
            channel = data.read(read(data))
            if channel == b"carpet-org-addition:fake_player_pathfinder":
                yield "path", data.read()
            if channel == b"tiscm:network/v1":
                yield data.read(read(data)).decode(), data.read()


def await_packet(kind, *fields):
    seen = []
    for key, data in packets():
        if key == kind and all(x in data for x in fields):
            return data
        if len(seen) < 12:
            seen.append((key, data[:140]))
    raise AssertionError((kind, fields, seen))


def issue(text):
    time.sleep(0.12)
    send(ids["SERVERBOUND_CHAT_COMMAND"], string(text))


def check(text, *expected):
    """Collect the complete set of chat responses before a separate command's acknowledgement."""
    issue(text)
    sentinel = "compat-log-end-" + str(time.monotonic_ns())
    issue('tellraw @s "' + sentinel + '"')
    output = bytearray()
    for key, data in packets():
        if key == "chat":
            if sentinel.encode() in data:
                break
            output += data
    else:
        raise AssertionError((text, output[:350]))
    for part in expected:
        assert part.encode() in output, (text, part, output[:540])
    print("PASS", text, len(output), flush=True)
    return output


def rule(key, value):
    chat("carpet " + key + " " + value, key, key, value)


def test_logs():
    token = "compat_log_probe"
    selector = "@e[tag=" + token + "]"
    check("execute unless entity " + selector + ' run tellraw @s "empty"', "empty")
    complete("/log ", ["clear", "tps", "packets", "item", "tnt", "microTiming", "xcounter"])
    check("log clear", "Unsubscribed from all logs")
    try:
        check("log badLogger", "Unknown logger: ", "badLogger")
        check("log tnt invalid", "Invalid option: ", "invalid")
        check("log tps", "subscribed to tps")
        check("log packets", "subscribed to packets")
        check("log entityIdCounter hud", "Subscribed to entityIdCounter(hud)")
        check("log lightQueue dynamic", "Subscribed to lightQueue(dynamic)")
        await_packet("tab", b"TPS: ", b"MSPT: ", b"I/", b"O/", b"EID ", b"LQ(overworld)")
        check("log", "Available logging options:", "tps", "lightQueue", "microTiming")
        rule("defaultLoggers", "tps,packets")
        probe = os.environ.get("COMPAT_LOG_GUEST", "CarpetGuest")
        assert re.fullmatch(r"[A-Za-z0-9_]{1,16}", probe) and probe.lower() != name.lower(), "expected a separate test guest"
        subprocess.run([sys.executable, __file__, str(port), probe, "defaults"], check=True, timeout=25)
        check("log item all", "Subscribed to item(all)")
        check("log xporb create", "Subscribed to xporb(create)")
        check("lifetime tracking start", "Lifetime tracking started")
        check('summon item 7.5 231.5 7.5 {Item:{id:"minecraft:brick",count:3},NoGravity:1b,Tags:["'
              + token + '"]}', "[item]", "created")
        check('summon experience_orb 7.5 232.5 7.5 {Value:5s,NoGravity:1b,Tags:["'
              + token + '"]}', "[xporb]", "created")
        check("lifetime item spawning", "S/R 1/0", "command")
        check("removeentity " + selector, "Removed ", " entities")
        check("lifetime item removal", "S/R 1/1", "Removal reasons")
        check("lifetime tracking stop", "Lifetime tracking stopped")
        check("log item clear", "Unsubscribed from item")
        check("log tps", "unsubscribed from tps")
        check("log clear", "Unsubscribed from all logs")
    finally:
        issue("removeentity " + selector)
        issue("lifetime tracking stop")
        issue("log clear")
        rule("defaultLoggers", "none")
    print("PASS HUD, guest defaults and denial, entity loggers and lifetime counts")


def path_packet(expected):
    messages = bytearray()
    for key, data in packets():
        if key == "chat":
            messages += data
        elif key == "path":
            entity, count = struct.unpack_from(">ii", data)
            assert 0 <= count and len(data) == 8 + count * 24, (entity, count, len(data))
            points = list(struct.iter_unpack(">ddd", data[8:]))
            assert all(math.isfinite(c) for p in points for c in p)
            if expected == "route" and entity > 0 and count >= 2:
                assert points[0] != points[-1] and any(p[0] > points[0][0] for p in points[1:]), points
                print("PASS path", entity, count, points[0], points[-1])
                return entity
            if expected == entity and count == 0:
                print("PASS stop clears path", entity)
                return
            if expected == "clear" and entity == -1 and not count:
                print("PASS clear all paths", entity, count)
                return
    raise AssertionError((expected, messages[:660]))


def test_path():
    logger = "fakePlayerPathfinding"
    bot = os.environ.get("COMPAT_LOG_PATH_BOT")
    created = False
    if bot:
        assert re.fullmatch(r"[A-Za-z0-9]{3,16}", bot) and bot.lower() != name.lower()
        assert bot.encode() not in check("player list")
    complete("/log ", [logger])
    check("log " + logger + " clear", "Unsubscribed from " + logger)
    try:
        check("log " + logger, "subscribed to " + logger)
        if bot:
            check("player " + bot + " spawn", bot)
            created = True
            check("player list", bot)
            issue("execute at " + bot + " run playerAction " + bot + " goto block ~6 ~ ~")
            entity = path_packet("route")
            issue("playerAction " + bot + " stop")
            path_packet(entity)
        issue("log " + logger + " clear")
        path_packet("clear")
        check("log " + logger, "subscribed to " + logger)
        issue("log " + logger)
        path_packet("clear")
    finally:
        if created:
            check("player " + bot + " kill")
            assert bot.encode() not in check("player list")
        check("log " + logger + " clear", "Unsubscribed from " + logger)
    print("PASS hidden fake player path logger registration, subscription, explicit clear and toggle off")


def test_tick():
    pos = "7 231 7"
    check("execute if block " + pos + ' air run tellraw @s "empty"', "empty")
    try:
        rule("tickCommandCarpetfied", "true")
        complete("/tick ", ["warp", "sprint", "health", "entities", "freeze", "query"])
        complete("/tick sprint ", ["status", "stop"])
        check("tick freeze deep", "Game deeply frozen.")
        check("tick query", "Game deeply frozen.")
        check("tick freeze", "commands.tick.status.running")
        check("tick warp 20t", "commands.tick.status.sprinting")
        check("tick sprint status", "Starter: ", "CarpetTester", "TPS")
        rule("tickCommandCarpetfied", "false")
        complete("/tick ", ["sprint", "freeze"], ["warp", "health", "entities"])
        check("refresh inventory", "Inventory refreshed")
        check("refresh chunk current", "Refreshed ", " chunks")
        check("refresh chunk at 500000 500000", "not within your view distance")
        check("setblock " + pos + " oak_log[axis=x]", "commands.setblock.success")
        check("fill " + pos + " " + pos + " birch_log softreplace", "commands.fill.success")
        check("execute if block " + pos + ' birch_log[axis=x] run tellraw @s "axis-ok"', "axis-ok")
        check("raycast block 7.5 233.0 7.5 7.5 230.0 7.5", "Raycast hit", "birch_log")
        rule("opPlayerNoCheat", "true")
        check("setblock " + pos + " air", "command.")
        check("execute if block " + pos + ' birch_log[axis=x] run tellraw @s "unchanged"', "unchanged")
    finally:
        issue("tick unfreeze")
        rule("tickCommandCarpetfied", "false")
        rule("opPlayerNoCheat", "false")
        issue("setblock " + pos + " air strict")
        check("execute if block " + pos + ' air run tellraw @s "empty"', "empty")
    print("PASS tick aliases, freezing, permission changes, refresh, softreplace and raycast")


def tis_payload(key, nbt):
    send(ids["SERVERBOUND_CUSTOM_PAYLOAD"], string("tiscm:network/v1") + string(key) + nbt)


def tis_compound(*parts):
    return b"\x0a" + b"".join(parts) + b"\0"


def tis_string(key, value):
    return b"\x08" + utf(key) + utf(value)


def transfer(command, expected, completed_pongs):
    issue("speedtest " + command)
    pings = downloads = uploads = 0
    for key, data in packets(18):
        if key == "speed_test_ping":
            assert utf("ping") in data and utf("magic") in data and utf("timestamp") in data
            pong = data.replace(utf("ping"), utf("pong"), 1)
            tis_payload(key, pong)
            if command.startswith("download"):
                completed_pongs.append(pong)
            pings += 1
        elif key == "speed_test_download_payload":
            assert b"\x07" + utf("buf") + struct.pack(">i", 16384 - 60) in data
            downloads += 1
        elif key == "speed_test_upload_request":
            assert utf("size_mb") + struct.pack(">i", 1) in data
            # Reproduce a late pong from a previous download without relying on Netty timing.
            tis_payload("speed_test_ping", completed_pongs[-1])
            buf = bytes(16384 - 60)
            frame = tis_compound(b"\x07" + utf("buf") + struct.pack(">i", len(buf)) + buf)
            for _ in range(64):
                tis_payload("speed_test_upload_payload", frame)
                uploads += 1
        elif key == "speed_test_abort":
            raise AssertionError("unexpected abort " + command)
        elif key == "chat" and expected in data:
            print("PASS", command, "pings", pings, "downloads", downloads, "uploads", uploads, flush=True)
            return pings, downloads, uploads
    raise AssertionError((command, pings, downloads, uploads))


def test_tis():
    try:
        rule("commandSpeedTest", "ops")
        rule("speedTestCommandMaxTestSize", "1")
        rule("tiscmNetworkProtocol", "true")
        check("speedtest ping 1", "Client does not support")
        tis_payload("hi", tis_compound(tis_string("platform_name", "loopback"), tis_string("platform_version", "1")))
        await_packet("hello", utf("platform_name"), utf("RedVein"), utf("platform_version"))
        await_packet("supported_c2s_packets", utf("hi"), utf("speed_test_upload_payload"), utf("speed_test_ping"))
        capabilities = ["mspt_metrics_sample", "speed_test_download_payload", "speed_test_upload_request",
                        "speed_test_ping", "speed_test_abort"]
        tis_payload("supported_s2c_packets", tis_compound(b"\x09" + utf("supported_s2c_packets")
                    + b"\x08" + struct.pack(">i", len(capabilities)) + b"".join(map(utf, capabilities))))
        rule("syncServerMsptMetricsData", "true")
        await_packet("mspt_metrics_sample", utf("version") + struct.pack(">i", 2), utf("tick_server_method"),
                     utf("nanosecond"), utf("millisecond"))
        rule("syncServerMsptMetricsData", "false")
        check("speedtest download 2", "exceeds speedTestCommandMaxTestSize")
        completed_pongs = []
        assert transfer("ping 2 0", b"Ping done: 2 received", completed_pongs)[0] == 2
        assert transfer("download 1", b"download done: 1.00/1.00", completed_pongs)[1] == 64
        assert transfer("upload 1", b"upload done: 1.00/1.00", completed_pongs)[2] == 64
        rule("tiscmNetworkProtocol", "false")
        check("speedtest ping 1", "TISCM network protocol is disabled")
        rule("tiscmNetworkProtocol", "true")
        check("speedtest ping 1", "Client does not support")
    finally:
        issue("speedtest abort")
        rule("syncServerMsptMetricsData", "false")
        rule("tiscmNetworkProtocol", "false")
        rule("speedTestCommandMaxTestSize", "10")
        rule("commandSpeedTest", "false")
    print("PASS TISCM negotiation, metrics, bounded transfer, ping and capability reset")


if mode == "defaults":
    await_packet("tab", b"TPS: ", b"I/", b"O/")
    chat("log clear CarpetTester", "requires operator privileges")
    chat("log clear", "Unsubscribed from all logs")
    print("PASS new guest HUD and denial")
elif mode == "logs":
    test_logs()
elif mode == "path":
    test_path()
elif mode == "tick":
    test_tick()
else:
    test_tis()
