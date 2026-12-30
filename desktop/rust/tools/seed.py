# Fills a database the brain has created with made-up songs, for checks and pictures.
#   python seed.py <data folder> [songs] [--files] [--covers]
# 5,000 songs, 500 albums, 300 artists, 40 playlists, 2 years of history. Every name is invented.
# With --files, also creates 30 made-up downloaded 4-minute Ogg Opus files with format and lyrics rows
# so tools/measure.ps1 -Files can measure playback and 15 skips without YouTube.
# --covers (with --files) gives each downloaded song a plain one-colour cover, saved beside the
# downloads under a made-up address, so it shows without the internet.
# The brain must not be running. Never point it at the folder of the installed app.
import os
import random
import sqlite3
import struct
import sys
import time

args = sys.argv[1:]
with_files = False
with_covers = False
positional = []
for arg in args:
    if arg == "--files":
        with_files = True
    elif arg == "--covers":
        with_covers = True
    else:
        positional.append(arg)

data = os.path.abspath(positional[0])
songs = int(positional[1]) if len(positional) > 1 else 5000
real = os.path.join(os.environ.get("APPDATA", ""), "YumaDesktop").lower()
if data.lower() == real or data.lower().startswith(real + os.sep):
    sys.exit("refused: that is the data folder of the installed app")

random.seed(7)
now = int(time.time() * 1000)
DAY = 86_400_000
WORDS = "amber river paper lantern quiet harbour violet engine northern orchard glass meadow".split()


def name(n, words=2):
    return " ".join(random.choice(WORDS).title() for _ in range(words)) + f" {n}"


db = sqlite3.connect(os.path.join(data, "db", "song.db"))
albums = max(1, songs // 10)
artists = max(1, songs // 17)


def insert(table, rows):
    columns = ",".join(f"`{c}`" for c in rows[0])
    marks = ",".join("?" * len(rows[0]))
    db.executemany(f"INSERT OR REPLACE INTO {table} ({columns}) VALUES ({marks})", [tuple(r.values()) for r in rows])


insert("artist", [
    dict(id=f"UCseed{a}", name=name(a), lastUpdateTime=now, isLocal=0, bookmarkedAt=now - a * 1000 if a % 7 == 0 else None)
    for a in range(artists)
])
insert("album", [
    dict(id=f"MPREseed{a}", title=name(a), songCount=10, duration=2000, explicit=0, lastUpdateTime=now, isLocal=0,
         bookmarkedAt=now - a * 1000 if a % 5 == 0 else None)
    for a in range(albums)
])
insert("album_artist_map", [dict(albumId=f"MPREseed{a}", artistId=f"UCseed{a % artists}", order=0) for a in range(albums)])

song_rows, artist_maps, album_maps = [], [], []
for s in range(songs):
    album = s // 10 % albums
    liked = 1 if s % 9 == 0 else 0
    song_rows.append(dict(
        id=f"seed{s:07d}", title=name(s, 3), duration=120 + s % 200, albumId=f"MPREseed{album}", albumName=f"Album {album}",
        explicit=1 if s % 23 == 0 else 0, liked=liked, likedDate=now - s * 60_000 if liked else None, totalPlayTime=0,
        inLibrary=now - s * 30_000, isLocal=0, likedYtm=0, likedSpotify=0))
    artist_maps.append(dict(songId=f"seed{s:07d}", artistId=f"UCseed{album % artists}", position=0))
    album_maps.append(dict(songId=f"seed{s:07d}", albumId=f"MPREseed{album}", index=s % 10))
insert("song", song_rows)
insert("song_artist_map", artist_maps)
insert("song_album_map", album_maps)

insert("playlist", [
    dict(id=f"LPseed{p:02d}", name=f"Mix {name(p)}", createdAt=now - p * DAY, lastUpdateTime=now, isEditable=1,
         bookmarkedAt=now, isLocal=0, isAutoSync=0, isHidden=0)
    for p in range(40)
])
insert("playlist_song_map", [
    dict(playlistId=f"LPseed{p:02d}", songId=f"seed{(p * 101 + n * 7) % songs:07d}", position=n)
    for p in range(40) for n in range(30)
])

events = [
    dict(songId=f"seed{int(random.paretovariate(1.2)) % songs:07d}", timestamp=now - random.randrange(730 * DAY),
         playTime=random.randrange(30_000, 240_000))
    for _ in range(12_000)
]
insert("event", events)
db.execute("UPDATE song SET totalPlayTime = (SELECT COALESCE(SUM(playTime), 0) FROM event WHERE event.songId = song.id)")


def make_silent_ogg_opus(seconds=240):
    """Builds a valid 48 kHz stereo Ogg Opus file of silence (RFC 7845), pure stdlib."""
    crc_table = []
    for i in range(256):
        r = i << 24
        for _ in range(8):
            r = ((r << 1) ^ 0x04C11DB7) & 0xFFFFFFFF if (r & 0x80000000) else (r << 1) & 0xFFFFFFFF
        crc_table.append(r)

    def ogg_crc(buf):
        crc = 0
        for b in buf:
            crc = ((crc << 8) ^ crc_table[((crc >> 24) ^ b) & 0xFF]) & 0xFFFFFFFF
        return crc

    def page(header_type, granule, serial, seq, packets):
        lacing = bytearray()
        body = bytearray()
        for pkt in packets:
            n = len(pkt)
            while n >= 255:
                lacing.append(255)
                n -= 255
            lacing.append(n)
            body.extend(pkt)
        hdr = bytearray(struct.pack("<4sBBqIIIB", b"OggS", 0, header_type, granule, serial, seq, 0, len(lacing)))
        raw = bytes(hdr) + bytes(lacing) + bytes(body)
        crc = ogg_crc(raw)
        hdr[22:26] = struct.pack("<I", crc)
        return bytes(hdr) + bytes(lacing) + bytes(body)

    serial = 0x59554D41
    # OpusHead: version 1, 2 channels, pre-skip 312, 48000 Hz, gain 0, channel mapping 0
    opus_head = struct.pack("<8sBBHIhB", b"OpusHead", 1, 2, 312, 48000, 0, 0)
    vendor = b"yuma-seed"
    opus_tags = b"OpusTags" + struct.pack("<I", len(vendor)) + vendor + struct.pack("<I", 0)
    # Valid 20 ms 48 kHz stereo silent Opus frame (960 samples).
    silent_frame = b"\xFC\xFF\xFE"

    out = bytearray()
    out.extend(page(0x02, 0, serial, 0, [opus_head]))
    out.extend(page(0x00, 0, serial, 1, [opus_tags]))
    granule = 312
    for sec in range(seconds):
        granule += 50 * 960
        flags = 0x04 if sec == seconds - 1 else 0x00
        out.extend(page(flags, granule, serial, 2 + sec, [silent_frame] * 50))
    return bytes(out)


if with_files:
    downloads_dir = os.path.join(data, "downloads")
    os.makedirs(downloads_dir, exist_ok=True)
    opus_bytes = make_silent_ogg_opus(240)
    count = min(30, max(0, songs - 1))
    # Start at seed0000001 (liked=0) so pressing bar:Like toggles from unliked to liked.
    dl_ids = [f"seed{1 + i:07d}" for i in range(count)]
    first_path = None
    for sid in dl_ids:
        target = os.path.join(downloads_dir, f"{sid}.audio")
        if os.path.exists(target):
            os.remove(target)
        if first_path is None:
            with open(target, "wb") as f:
                f.write(opus_bytes)
            first_path = target
        else:
            try:
                os.link(first_path, target)
            except OSError:
                with open(target, "wb") as f:
                    f.write(opus_bytes)
    db.executemany(
        "UPDATE song SET dateDownload = ?, duration = 240 WHERE id = ?",
        [(now - i * 1000, sid) for i, sid in enumerate(dl_ids)],
    )
    insert("format", [
        dict(
            id=f"{sid}_YT_MUSIC",
            itag=251,
            mimeType="audio/ogg; codecs=opus",
            codecs="opus",
            bitrate=128000,
            sampleRate=48000,
            contentLength=len(opus_bytes),
            loudnessDb=-14.0,
            perceptualLoudnessDb=None,
            playbackUrl=None,
            bitsPerSample=None,
        )
        for sid in dl_ids
    ])
    sample_lyrics = "\n".join(
        f"[{m:02d}:{s:02d}.00]Invented lyrics line {m * 6 + s // 10 + 1}"
        for m in range(4) for s in range(0, 60, 10)
    )
    if "--words" in sys.argv:
        # Word times are read from TTML only: 60 lines of 8 words, two words a second.
        def at(seconds):
            return f"{int(seconds // 60):02d}:{seconds % 60:06.3f}"

        lines = []
        for i in range(60):
            words = f"Made up words number {i + 1} for testing here".split()
            spans = " ".join(
                f'<span begin="{at(i * 4 + k * 0.5)}" end="{at(i * 4 + k * 0.5 + 0.45)}">{word}</span>'
                for k, word in enumerate(words)
            )
            lines.append(f'<p begin="{at(i * 4)}" end="{at(i * 4 + 4)}">{spans}</p>')
        body = "".join(lines)
        sample_lyrics = f'<tt xmlns="http://www.w3.org/ns/ttml"><body><div>{body}</div></body></tt>'
    insert("lyrics", [
        dict(id=sid, lyrics=sample_lyrics, source="REMOTE", updatedAt=now)
        for sid in dl_ids
    ])

    if with_covers:
        import hashlib
        import zlib

        def png(red, green, blue, side=64):
            def chunk(kind, body):
                return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))

            rows = (b"\x00" + bytes((red, green, blue)) * side) * side
            head = struct.pack(">IIBBBBB", side, side, 8, 2, 0, 0, 0)
            return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", head) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")

        covers = os.path.join(data, "downloads", "covers")
        os.makedirs(covers, exist_ok=True)
        for k, sid in enumerate(dl_ids):
            url = f"https://covers.invalid/{sid}"
            db.execute("UPDATE song SET thumbnailUrl = ? WHERE id = ?", (url, sid))
            # The name `SavedCovers.nameOf` gives: nothing is resized for an address like this.
            with open(os.path.join(covers, hashlib.sha1(url.encode()).hexdigest()), "wb") as out:
                out.write(png(40 + k * 7, 90, 220 - k * 6))

db.commit()
db.close()
print(f"seeded {songs} songs" + (f" ({count} downloaded files)" if with_files else ""))
