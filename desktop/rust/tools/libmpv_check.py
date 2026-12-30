# Yuma Desktop: unofficial desktop port of YumaPlayer.
# GPL-3.0 License | Contributors: see git history
"""Checks a libmpv-2.dll the way the player uses it (step R8.4). Never makes a sound.

The options are those of player/MpvPlayerEngine.kt, the filters those of player/AudioOptions.kt,
the output is mpv's silent one (ao=null). Python 3 only, nothing to install.

  python libmpv_check.py --dll <file> play <audio files>           to the end, then seek and speed
  python libmpv_check.py --dll <file> silence <file> <gap seconds> "skip silence" cuts the gap
  python libmpv_check.py --dll <file> http <audio file>            over 127.0.0.1, with a header
  python libmpv_check.py --dll <file> url <https address>          over the internet (TLS)
  python libmpv_check.py --dll <file> refuse <https address>       a bad certificate must be refused
  python libmpv_check.py --dll <file> measure <audio file> <seconds>   memory and processor
"""

import argparse
import ctypes
import os
import sys
import threading
import time
from ctypes import c_char_p, c_double, c_int, c_uint64, c_void_p
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SKIP_SILENCE = "silenceremove=stop_periods=-1:stop_duration=0.5:stop_threshold=-50dB:timestamp=copy"
LEVEL_DOWN = ["volume=-6.00dB"]
LEVEL_UP = ["volume=2.00dB", "alimiter=limit=0.98:level=disabled"]

OPTIONS = [
    ("vid", "no"), ("video", "no"), ("audio-display", "no"), ("ao", "null"),
    ("audio-client-name", "Yuma Desktop"), ("idle", "yes"), ("terminal", "no"), ("config", "no"),
    ("load-scripts", "no"), ("ytdl", "no"), ("osc", "no"), ("input-default-bindings", "no"),
    ("volume-max", "100"), ("network-timeout", "15"),
    ("demuxer-max-bytes", "24MiB"), ("demuxer-max-back-bytes", "8MiB"),
]

END_FILE, FILE_LOADED, LOG_MESSAGE = 7, 8, 2
REASON_EOF, REASON_ERROR = 0, 4


class Event(ctypes.Structure):
    _fields_ = [("event_id", c_int), ("error", c_int), ("reply_userdata", c_uint64), ("data", c_void_p)]


class EndFile(ctypes.Structure):
    _fields_ = [("reason", c_int), ("error", c_int)]


class LogMessage(ctypes.Structure):
    _fields_ = [("prefix", c_char_p), ("level", c_char_p), ("text", c_char_p)]


def load(path):
    mpv = ctypes.CDLL(os.path.abspath(path))
    for name, result, arguments in [
        ("mpv_create", c_void_p, []),
        ("mpv_initialize", c_int, [c_void_p]),
        ("mpv_terminate_destroy", None, [c_void_p]),
        ("mpv_set_option_string", c_int, [c_void_p, c_char_p, c_char_p]),
        ("mpv_set_property_string", c_int, [c_void_p, c_char_p, c_char_p]),
        ("mpv_get_property_string", c_void_p, [c_void_p, c_char_p]),
        ("mpv_free", None, [c_void_p]),
        ("mpv_command", c_int, [c_void_p, ctypes.POINTER(c_char_p)]),
        ("mpv_request_log_messages", c_int, [c_void_p, c_char_p]),
        ("mpv_wait_event", ctypes.POINTER(Event), [c_void_p, c_double]),
        ("mpv_error_string", c_char_p, [c_int]),
    ]:
        function = getattr(mpv, name)
        function.restype, function.argtypes = result, arguments
    return mpv


class Failed(Exception):
    pass


refused_options = set()


class Player:
    def __init__(self, mpv):
        self.mpv = mpv
        self.log = []
        self.ctx = mpv.mpv_create()
        if not self.ctx:
            raise Failed("mpv_create")
        for name, value in OPTIONS:
            # As the engine does, a refused option is noted and the player starts all the same:
            # a library without scripting does not know "load-scripts" and the like.
            code = mpv.mpv_set_option_string(self.ctx, name.encode(), value.encode())
            if code < 0 and name not in refused_options:
                refused_options.add(name)
                print(f"  note: this library has no option {name}={value} ({mpv.mpv_error_string(code).decode()})")
        self.ok(mpv.mpv_initialize(self.ctx), "mpv_initialize")
        mpv.mpv_request_log_messages(self.ctx, b"warn")

    def ok(self, code, what):
        if code < 0:
            raise Failed(f"{what}: {self.mpv.mpv_error_string(code).decode()}")

    def command(self, *words):
        array = (c_char_p * (len(words) + 1))(*[w.encode() for w in words], None)
        self.ok(self.mpv.mpv_command(self.ctx, array), words[0] + " " + " ".join(words[1:2]))

    def get(self, name):
        pointer = self.mpv.mpv_get_property_string(self.ctx, name.encode())
        if not pointer:
            return None
        try:
            return ctypes.cast(pointer, c_char_p).value.decode("utf-8", "replace")
        finally:
            self.mpv.mpv_free(pointer)

    def set(self, name, value):
        self.ok(self.mpv.mpv_set_property_string(self.ctx, name.encode(), value.encode()), f"set {name}")

    def filters(self, filters):
        if filters:
            self.command("af", "set", ",".join(f"lavfi=[{f}]" for f in filters))
        else:
            self.command("af", "clr", "")

    def event(self, seconds):
        event = self.mpv.mpv_wait_event(self.ctx, seconds).contents
        if event.event_id == LOG_MESSAGE:
            message = ctypes.cast(event.data, ctypes.POINTER(LogMessage)).contents
            line = f"{message.level.decode()} [{message.prefix.decode()}] {message.text.decode('utf-8', 'replace').strip()}"
            self.log.append(line)
        return event

    def wait(self, wanted, seconds=20.0):
        """Waits for one kind of event. An end of the file that was not asked for is a failure."""
        until = time.monotonic() + seconds
        while time.monotonic() < until:
            event = self.event(0.1)
            if event.event_id == END_FILE:
                end = ctypes.cast(event.data, ctypes.POINTER(EndFile)).contents
                if end.reason == REASON_ERROR:
                    raise Failed("the song failed: " + self.mpv.mpv_error_string(end.error).decode())
                if wanted == END_FILE and end.reason == REASON_EOF:
                    return
                if end.reason == REASON_EOF:
                    raise Failed("ended too early")
            elif event.event_id == wanted:
                return
        raise Failed(f"nothing happened for {seconds} s (waiting for event {wanted})")

    def load(self, address):
        started = time.monotonic()
        self.command("loadfile", address, "replace")
        self.wait(FILE_LOADED)
        return started

    def duration(self):
        for _ in range(100):
            value = self.get("duration")
            if value:
                return float(value)
            self.event(0.05)
        raise Failed("no length")

    def position(self):
        return float(self.get("time-pos") or 0.0)

    def close(self):
        self.mpv.mpv_terminate_destroy(self.ctx)


def check(condition, what):
    if not condition:
        raise Failed(what)


def play(mpv, path):
    """To the end at normal speed with level-up filters on; then seek, speed and the other setting."""
    player = Player(mpv)
    try:
        player.filters(LEVEL_UP)
        started = player.load(path)
        length = player.duration()
        codec = player.get("audio-codec-name")
        container = player.get("file-format")
        check(codec, "no audio decoder")
        player.wait(END_FILE, length + 15)
        took = time.monotonic() - started
        check(length - 0.8 <= took <= length + 4, f"{length:.1f} s of sound took {took:.1f} s")

        player.set("pause", "yes")
        player.load(path)
        player.command("seek", f"{length / 2:.3f}", "absolute", "exact")
        for _ in range(20):
            player.event(0.05)
        check(abs(player.position() - length / 2) < 0.3, f"seek to {length / 2:.1f}, now at {player.position():.2f}")
        player.filters(LEVEL_DOWN)
        player.set("speed", "2.000")
        started = time.monotonic()
        player.set("pause", "no")
        player.wait(END_FILE, length + 15)
        took = time.monotonic() - started
        check(took <= length / 2 * 0.8 + 1.0, f"at double speed, {length / 2:.1f} s of sound took {took:.1f} s")
        refused = [line for line in player.log if "filter" in line.lower()]
        check(not refused, f"filter trouble: {refused[:2]}")
        print(f"  ok  {os.path.basename(path)}: {container}, {codec}, {length:.1f} s; to the end, seek, 2x, filters")
    finally:
        player.close()


def silence(mpv, path, gap):
    """With "skip silence" the quiet gap must be left out."""
    player = Player(mpv)
    try:
        player.filters([SKIP_SILENCE] + LEVEL_DOWN)
        started = player.load(path)
        length = player.duration()
        player.wait(END_FILE, length + 15)
        took = time.monotonic() - started
        check(took <= length - gap + 1.5, f"{length:.1f} s with a {gap:.1f} s gap took {took:.1f} s")
        print(f"  ok  skip silence: {length:.1f} s with a {gap:.1f} s gap played in {took:.1f} s")
    finally:
        player.close()


class Ranges(BaseHTTPRequestHandler):
    """Serves one file, with byte ranges, and only to a request that carries the test header."""

    data = b""
    ranged = 0

    def do_GET(self):
        if self.headers.get("X-Yuma-Test") != "yes, please":
            self.send_error(403)
            return
        first, last = 0, len(self.data) - 1
        wanted = self.headers.get("Range", "")
        if wanted.startswith("bytes="):
            start, _, end = wanted[6:].partition("-")
            first = int(start or 0)
            last = int(end) if end else last
            Ranges.ranged += 1
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {first}-{last}/{len(self.data)}")
        else:
            self.send_response(200)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(last - first + 1))
        self.end_headers()
        try:
            self.wfile.write(self.data[first : last + 1])
        except ConnectionError:
            pass

    def log_message(self, *arguments):
        pass


def http(mpv, path):
    with open(path, "rb") as file:
        Ranges.data = file.read()
    server = ThreadingHTTPServer(("127.0.0.1", 0), Ranges)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    player = Player(mpv)
    try:
        address = f"http://127.0.0.1:{server.server_address[1]}/song?sig=secret"
        player.command("change-list", "http-header-fields", "append", "X-Yuma-Test: yes, please")
        player.load(address)
        length = player.duration()
        player.command("seek", f"{length * 0.7:.3f}", "absolute", "exact")
        player.wait(END_FILE, length + 15)
        print(f"  ok  http on this computer: header sent, seek, to the end ({Ranges.ranged} range requests)")
    finally:
        player.close()
        server.shutdown()


def url(mpv, address):
    player = Player(mpv)
    try:
        player.load(address)
        length = player.duration()
        player.wait(END_FILE, length + 30)
        print(f"  ok  https: {length:.1f} s to the end")
    finally:
        for line in player.log:
            print("      " + line)
        player.close()


def refuse(mpv, address):
    player = Player(mpv)
    try:
        try:
            player.load(address)
        except Failed:
            for _ in range(20):
                player.event(0.05)  # the log lines can arrive after the failure
            words = " ".join(player.log).lower()
            for line in player.log:
                print("      " + line)
            check(any(w in words for w in ("certificate", "tls", "schannel", "sec_e", "0x8009")),
                  "refused, but not because of the certificate")
            print("  ok  https with a bad certificate is refused")
            return
        raise Failed("a bad certificate was accepted")
    finally:
        player.close()


class Counters(ctypes.Structure):
    _fields_ = [("cb", ctypes.c_uint32), ("faults", ctypes.c_uint32)] + [
        (name, ctypes.c_size_t)
        for name in ("peak", "working", "qpp", "qp", "qpnp", "qnp", "pagefile", "peakpagefile",
                     "private", "private_working", "shared")
    ]


def memory_mb():
    """(private working set, private bytes) of this process, in MB."""
    kernel = ctypes.WinDLL("kernel32")
    kernel.GetCurrentProcess.restype = c_void_p
    kernel.K32GetProcessMemoryInfo.argtypes = [c_void_p, c_void_p, ctypes.c_uint32]
    counters = Counters()
    counters.cb = ctypes.sizeof(counters)
    kernel.K32GetProcessMemoryInfo(kernel.GetCurrentProcess(), ctypes.byref(counters), counters.cb)
    return counters.private_working / 1048576, counters.private / 1048576


def measure(mpv_path, path, seconds):
    """What libmpv itself costs: this process holds nothing else worth speaking of."""
    before = memory_mb()
    mpv = load(mpv_path)
    player = Player(mpv)
    try:
        player.filters(LEVEL_DOWN)
        player.set("loop-file", "inf")
        player.load(path)
        time.sleep(3)
        busy, clock = time.process_time(), time.monotonic()
        while time.monotonic() - clock < seconds:
            player.event(1.0)
        core = 100 * (time.process_time() - busy) / (time.monotonic() - clock)
        now = memory_mb()
        print(f"  measure {os.path.basename(path)}: processor {core:.2f} % of one core over {seconds:.0f} s; "
              f"memory added {now[0] - before[0]:.1f} MB (private working set), {now[1] - before[1]:.1f} MB (private bytes)")
    finally:
        player.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dll", required=True)
    parser.add_argument("what", choices=["play", "silence", "http", "url", "refuse", "measure"])
    parser.add_argument("rest", nargs="+")
    args = parser.parse_args()
    try:
        if args.what == "measure":
            measure(args.dll, args.rest[0], float(args.rest[1]))
            return 0
        mpv = load(args.dll)
        if args.what == "play":
            for path in args.rest:
                play(mpv, path)
        elif args.what == "silence":
            silence(mpv, args.rest[0], float(args.rest[1]))
        elif args.what == "http":
            http(mpv, args.rest[0])
        elif args.what == "url":
            url(mpv, args.rest[0])
        else:
            refuse(mpv, args.rest[0])
    except Failed as failed:
        print(f"FAILED {args.what} {' '.join(args.rest)}: {failed}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
