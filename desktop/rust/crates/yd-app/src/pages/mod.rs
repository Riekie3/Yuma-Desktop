// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/items/{PageActions,TrackLinks}.kt and ui/library/DownloadControls.kt.

//! Shared building blocks for all Phase 4 pages: live song marks, formatted card subtitles,
//! song rows, item cards, horizontal shelves, right-click menus, dialogs and page chrome.

#[cfg(test)]
mod tests;

pub mod explore;
pub mod history;
pub mod home;
pub mod items;
pub mod library;
pub mod menus;
pub mod news;
pub mod online;
pub mod playlists;
pub mod search;
pub mod stats;

use std::collections::{HashMap, HashSet};

use yd_bridge::library::{MarkState, SongMarksValue};
use yd_bridge::messages::{Card, CardPage, Click, LinePart, Target, Track, TrackArtist};

use crate::shell::Page;
use crate::texts::{Text, Texts};

/// Download status of one song, kept up to date from `library::Watch::SongMarks`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DownloadMark {
    Done,
    Waiting,
    Running(Option<u32>),
    Paused,
    Failed,
}

/// Live liked, disliked and download marks for all songs, updated incrementally by the brain.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct MarksStore {
    pub liked: HashSet<String>,
    pub disliked: HashSet<String>,
    pub downloaded: HashSet<String>,
    pub waiting: HashMap<String, (MarkState, Option<u32>)>,
}

impl MarksStore {
    /// Applies one `SongMarksValue` update from the brain (`reset` clears previous state first).
    pub fn apply(&mut self, value: &SongMarksValue) {
        if value.reset {
            self.liked.clear();
            self.disliked.clear();
            self.downloaded.clear();
            self.waiting.clear();
        }
        for id in &value.unliked {
            self.liked.remove(id);
        }
        for id in &value.liked {
            self.liked.insert(id.clone());
        }
        for id in &value.undisliked {
            self.disliked.remove(id);
        }
        for id in &value.disliked {
            self.disliked.insert(id.clone());
        }
        for id in &value.undownloaded {
            self.downloaded.remove(id);
        }
        for id in &value.downloaded {
            self.downloaded.insert(id.clone());
        }
        for id in &value.settled {
            self.waiting.remove(id);
        }
        for item in &value.waiting {
            self.waiting.insert(item.id.clone(), (item.mark, item.percent));
        }
    }

    pub fn is_liked(&self, song_id: &str) -> bool {
        self.liked.contains(song_id)
    }

    pub fn is_disliked(&self, song_id: &str) -> bool {
        self.disliked.contains(song_id)
    }

    pub fn download_mark(&self, song_id: &str) -> Option<DownloadMark> {
        if let Some(&(state, percent)) = self.waiting.get(song_id) {
            return Some(match state {
                MarkState::Waiting => DownloadMark::Waiting,
                MarkState::Running => DownloadMark::Running(percent),
                MarkState::Paused => DownloadMark::Paused,
                MarkState::Failed => DownloadMark::Failed,
            });
        }
        self.downloaded.contains(song_id).then_some(DownloadMark::Done)
    }

    pub fn has_downloaded(&self) -> bool {
        !self.downloaded.is_empty()
    }
}

/// `75` -> `1:15`, `3725` -> `1:02:05` (`ResultRow.kt::formatDuration`).
pub fn format_duration(seconds: u32) -> String {
    let hours = seconds / 3600;
    let minutes = (seconds % 3600) / 60;
    let rest = seconds % 60;
    if hours > 0 { format!("{hours}:{minutes:02}:{rest:02}") } else { format!("{minutes}:{rest:02}") }
}

/// Looks up a string resource by its `strings.xml` key name.
pub fn text_by_name(name: &str) -> Option<Text> {
    Text::ALL.iter().copied().find(|text| text.name() == name)
}

/// Formats a single [`LinePart`] using the app's current language.
pub fn format_part(part: &LinePart, texts: &Texts) -> String {
    match part {
        LinePart::Text { text } => text.clone(),
        LinePart::Word { key, args } => match text_by_name(key) {
            Some(text) => {
                let values: Vec<&dyn std::fmt::Display> =
                    args.iter().map(|arg| arg as &dyn std::fmt::Display).collect();
                texts.format(text, &values)
            }
            None => key.clone(),
        },
        LinePart::Duration { seconds } => format_duration(*seconds),
    }
}

/// Joins [`LinePart`] entries with `" • "`, skipping empty parts.
pub fn format_line(parts: &[LinePart], texts: &Texts) -> String {
    parts
        .iter()
        .map(|part| format_part(part, texts))
        .filter(|part| !part.trim().is_empty())
        .collect::<Vec<_>>()
        .join(" • ")
}

/// Ids this app makes up for artists YouTube does not know (`TrackLinks.kt`).
const LOCAL_ARTIST_PREFIX: &str = "LA";
/// Albums with this prefix have a page on YouTube Music (`TrackLinks.kt`).
const YOUTUBE_ALBUM_PREFIX: &str = "MPRE";

/// "Go to artist": YouTube Music's page, or the library's list for a local-only artist.
pub fn artist_page(artist: &TrackArtist) -> Option<Page> {
    let id = artist.id.as_deref().map(str::trim).filter(|id| !id.is_empty())?;
    Some(if id.starts_with(LOCAL_ARTIST_PREFIX) {
        Page::LibraryArtist { id: id.to_owned(), title: artist.name.clone() }
    } else {
        Page::Artist { id: id.to_owned(), title: artist.name.clone() }
    })
}

/// "Go to album": YouTube Music's page, or the library's list.
pub fn track_album_page(track: &Track) -> Option<Page> {
    let id = track.album_id.as_deref().map(str::trim).filter(|id| !id.is_empty())?;
    let title = track
        .album_name
        .as_deref()
        .map(str::trim)
        .filter(|name| !name.is_empty())
        .unwrap_or(&track.title)
        .to_owned();
    Some(if id.starts_with(YOUTUBE_ALBUM_PREFIX) {
        Page::Album { id: id.to_owned(), title }
    } else {
        Page::LibraryAlbum { id: id.to_owned(), title }
    })
}

/// Page opened by clicking a non-song [`Card`].
pub fn card_open_page(card: &Card) -> Option<Page> {
    let Click::Open { page, id } = &card.click else { return None };
    let title = card.title.clone();
    Some(match page {
        CardPage::Album => Page::Album { id: id.clone(), title },
        CardPage::Artist => Page::Artist { id: id.clone(), title },
        CardPage::OnlinePlaylist => Page::OnlinePlaylist { id: id.clone(), title },
        CardPage::LibraryAlbum => Page::LibraryAlbum { id: id.clone(), title },
        CardPage::LibraryArtist => Page::LibraryArtist { id: id.clone(), title },
        CardPage::Playlist => Page::Playlist { id: id.clone(), title },
    })
}

/// Page opened by a [`Target`] from a shelf "See all" or mood tile.
pub fn target_page(target: &Target) -> Page {
    let id = target.id.clone();
    let title = target.title.clone();
    match target.page.as_str() {
        "album" => Page::Album { id, title },
        "artist" => Page::Artist { id, title },
        "artist_items" => Page::ArtistItems { id, params: target.params.clone(), title },
        "online_playlist" => Page::OnlinePlaylist { id, title },
        "spotify_playlist" => Page::SpotifyPlaylist { id, title },
        "new_releases" => Page::NewReleases,
        "charts" => Page::Charts,
        _ => Page::Browse { id, params: target.params.clone(), title },
    }
}

/// Collects all playable tracks from a slice of cards and returns `(tracks, index_of_card_id)`.
pub fn play_list_from_cards(cards: &[Card], clicked_id: &str) -> (Vec<Track>, usize) {
    let tracks: Vec<Track> = cards
        .iter()
        .filter_map(|card| match &card.click {
            Click::Play { track } => Some((**track).clone()),
            Click::Open { .. } => None,
        })
        .collect();
    let index = tracks.iter().position(|track| track.id == clicked_id).unwrap_or(0);
    (tracks, index)
}
