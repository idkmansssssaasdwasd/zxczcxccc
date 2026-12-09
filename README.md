# CustomDisc

Custom music discs and an MP3 player that play audio from YouTube, SoundCloud, TikTok and other links
through **Simple Voice Chat**.

## Build with GitHub (no tools needed on your PC)

1. Create a new repository on github.com (private is fine).
2. Upload everything in this folder (keep the `.github` folder) with "Add file -> Upload files", or `git push`.
3. Open the **Actions** tab -> the "Build plugin" run -> download the **customdisc-jar** artifact at the bottom.
4. Unzip it and put `customdisc-1.1.0.jar` in your server's `plugins` folder (replace the old jar).

If the build fails, open the failed run and send me the red error lines.

## Usage

| Action | How |
|---|---|
| Make a disc | `/customdisc <link>`, then right-click a jukebox with it |
| Play on MP3 player | hold/carry the MP3 player, `/customdisc play <link>` |
| Play / stop | right-click the MP3 player |
| Volume | `/customdisc volume 0-100`, or Shift+right-click (+10) / Shift+left-click (-10) |
| Admin | `/customdisc mp3`, `status`, `reload` |

Everyone within `mp3.range` blocks of the holder hears the MP3 player (the sound follows the holder).

Recipe: iron / **glass pane** / iron, iron / jukebox / iron, iron / redstone / iron.

## Who can hear it

Audio is delivered by Simple Voice Chat, so a player needs the **Simple Voice Chat mod** installed (Java).
Players without it, including Bedrock players joining through Geyser, cannot receive the audio; they only
see a "Now playing" action-bar message. Bedrock cannot run the Simple Voice Chat mod, so Bedrock audio
is not possible with this approach.

## YouTube "confirm you're not a bot"

The plugin does not try to evade this. If YouTube asks, give yt-dlp cookies from a logged-in browser
(use a throw-away account) in `config.yml`:

    tools:
      yt-dlp-extra-args: ["--cookies", "/path/to/cookies.txt"]

## Notes

* Built for Paper 1.21+ (Java 21). The MP3 player is an echo shard with a custom name, so Bedrock shows a
  proper icon and Java needs no resource pack. Old discs and old MP3 players keep working.
* Discs inside jukeboxes are returned (dropped) on server stop/restart.
