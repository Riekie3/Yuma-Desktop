# Fills a database the brain has created with made-up songs, for checks and pictures.
#   python seed.py <data folder> [songs]
# 5,000 songs, 500 albums, 300 artists, 40 playlists, 2 years of history. Every name is invented.
# The brain must not be running. Never point it at the folder of the installed app.
import os
import random
import sqlite3
import sys
import time

data = os.path.abspath(sys.argv[1])
songs = int(sys.argv[2]) if len(sys.argv) > 2 else 5000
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
db.commit()
db.close()
print(f"seeded {songs} songs")
