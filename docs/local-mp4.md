# Local MP4 playback

## Play a clip

1. Choose **Gallery → + → From computer** on a screen and select a local MP4.
2. If prompted, click **Install FFmpeg**. The game shows the download size, checks the files and continues automatically. Keep the screen open. **Cancel** skips the download and upload. You can still watch clips without installing anything. Upload permission, available storage and the screen's edit policy apply. Wait for preparation, upload and buffering to finish. The original stays on your computer. Everyone authorized to view the clip receives a converted copy, including any soundtrack.
3. Select a saved MP4 in the gallery to play it again. The gallery footer controls that video. Playlists and Up next keep their own transport and slide timers.

| Control | What happens |
| --- | --- |
| Timeline or double arrows | Seek to a point or skip five seconds. Seeking while paused keeps the frame still. |
| Play or pause | Resume from the current frame. Play after the end starts over. |
| Stop or restart | Stop returns to the first frame and holds it. Restart plays from the beginning. |
| Repeat | Switch between looping and playing once. Once holds the last frame. |
| Speed | Cycle through 1×, 1.5×, 2× and 0.5×. Audio pitch changes with speed. |
| Muted | Click to cycle personal sound through 25%, 50%, 75%, 100% and muted. Silent means there is no decoded audio. |

Playback changes require control permission and apply to other viewers. Your volume is personal and starts muted. Use the player button or Settings > Personal for finer control. One physical screen can play sound for you at a time. Selecting another screen switches the sound to that screen, even when both use the same file.

### Positional audio

Sound comes from the center of the screen. You can turn away or close the gallery and keep listening. Like Simply Speakers, the default range is 16 blocks with a curved falloff and a short fade at the boundary. Check both Master and Jukebox/Note Blocks in Minecraft's sound settings. Pause, freeze, stop and mute silence the source. Unloading the screen or leaving the world clears the selection. If the audio device changes, playback resynchronizes with the video clock.

On Minecraft 1.21.1 with Sable, sound follows the moving screen. Unresolved plots stay silent. Compatible Sound Physics installations can process the mono world source on modern clients. Classic Forge 1.12.2 uses positional sound without this optional integration. Simply Speakers is not required.

Use clips you have permission to share.

## Setup options

- **Already have FFmpeg?** The game checks PATH and common Unix installation folders first. No download prompt appears when it finds a working executable.
- **One-click setup** uses [imageio-ffmpeg 0.8.2 on PyPI](https://pypi.org/project/imageio-ffmpeg/0.8.2/#files). Only the uploader needs internet access, once. The game saves the verified executable under `simply_screens/tools` in the current Minecraft instance. No Python, system install, PATH change or restart is needed. Other instances have their own copies.
- **Offline setup** uses the optional Simply Screens FFmpeg companion for your platform. Keep its filename unchanged. Place the JAR in the instance's `simply_screens` folder, or in `mods` for Fabric and loaders with low-code mod support. The first import verifies and extracts the executable. For older Forge or loaders rejecting the JAR, use the `simply_screens` folder. Installing both ways is unnecessary.
- **Supported downloads** cover x64 and ARM64 JVMs on Windows, Linux (glibc 2.28+) and macOS (Intel 10.13+, Apple Silicon 12+). Other platforms can supply their own FFmpeg. If setup fails, check connectivity to `files.pythonhosted.org`, free disk space, execution permissions and OS compatibility. Retry or use the companion.
- **Removal** is local to this instance. Close Minecraft, remove the optional companion if present, and remove the FFmpeg copy under `simply_screens/tools`. Saved videos still play.

## Size and troubleshooting

- Source limits are 60 seconds and 256 MiB. Converted clips must fit both the server upload limit (5 MiB by default) and a 16 MiB video cap. Detailed footage often reaches the byte limit first. Trim the clip if the smaller automatic encode also exceeds the budget.
- Import keeps the aspect ratio inside 480 × 270 at 24 fps and retries inside 320 × 180 at lower quality. Audio uses one 22.05 kHz channel. FFmpeg must support the source codec. Try H.264/AAC for compatibility.
- The first play includes uploading and downloading the entire converted clip. Keep the gallery open to see progress. Cached plays skip the transfer. Remote video URLs, live streams and external tracks are unsupported.
- Screen formatting can freeze animations. If a video appears stuck, check the animation pause setting, video transport and screen visibility. Clients and servers need the updated build.

## Implementation and tradeoffs

[WATERMeDIA](https://www.curseforge.com/minecraft/mc-mods/watermedia/files/9403473/additional-files) separates its FFmpeg binaries from its playback API. Simply Screens runs FFmpeg only for local file selection. The installer uses fixed HTTPS URLs with redirects disabled, checks exact byte counts and SHA-256 pins for both the archive and executable, and extracts only the expected member. It verifies managed executables again on reuse. An MP4, server packet or remote image cannot supply an install URL or trigger setup.

To build an offline companion locally, run `python tools/build_ffmpeg_companion.py windows-x64` from the repository. Replace the platform with `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64` or `macos-arm64` as needed. The script takes an optional `--wheel` path for offline builds. It uses the same pinned upstream artifacts as the installer. The main mod contains no FFmpeg binary. Companion packaging is for local use. Review each upstream binary's license and corresponding source requirements before publishing it separately.

The importer forces the [MOV/MP4 demuxer](https://ffmpeg.org/ffmpeg-formats.html#mov_002fmp4_002f3gp), disables external data references and limits [input protocols](https://ffmpeg.org/ffmpeg-protocols.html) to files. The server and viewers never launch a decoder process for received data.

The internal SSV1 format stores a bounded JPEG index and optional PCM. Independent frames cost more transfer bytes than inter-frame compression but allow direct seeks without replaying from an earlier keyframe. Servers check the index, dimensions, scan structure and audio bounds. Clients decode a poster, then use two shared workers and a four-frame window. Each active display reuses a dynamic texture. The rolling window follows the world clock and drops obsolete frames under load, similar to [Unity's frame skipping for synchronization](https://docs.unity3d.com/ja/current/ScriptReference/Video.VideoPlayer-canSetSkipOnDrop.html).

The client limits resident encoded video to 48 MiB and keeps up to eight display buffers. World tick rate affects playback. Server saves retain the timeline on each anchor. Loaded linked anchors receive transport changes. Unloaded links, heavy texture churn, nonstandard frame rates, audio devices and low-TPS servers need additional testing.

## Local verification

In separate Windows x64 Fabric 1.21.1 test instances with FFmpeg removed from PATH, selecting an MP4 opened the setup dialog. Clicking **Install FFmpeg** downloaded the pinned package, verified and cached the executable and reached playback on a localhost server without a restart. A second client run confirmed that **Cancel** created no tool folder and performed no upload. Adding the offline companion to that instance and selecting the file again reached playback without downloading FFmpeg. All six companion archives were assembled and checked against their executable pins. Only Windows x64 was run natively.

A Fabric 1.21.1 dedicated server and two clients on the same Windows machine used a six-second H.264 test pattern with a silent AAC track. An isolated test harness called the gallery upload handler with a local path, then issued the normal control packets. Both clients observed the same pause, paused seek, resume, repeat, speed, stop and restart state changes. Screenshots showed changing world-space frames and the compact gallery footer. The output device opened successfully. Audible quality and physical file-picker input still need a manual check.

The probe sampled the displayed frame index at client tick end. Pairing nearest timestamps within 30 ms gave 591 pairs. The median difference was zero frames, p95 was two frames (83 ms of media time) and the maximum was four frames. This includes a 1.5× segment and intentional pauses. The first upload through to playable video took about 23 seconds on localhost. These are observations before the final queue cap and bulk pixel-read optimization. They do not measure GPU frame times, internet latency or the earlier HUD experiment's tick budget.

To generate the same source without third-party content, run these commands in a scratch directory.

```sh
ffmpeg -f lavfi -i testsrc2=size=640x360:rate=30 -t 6 -pix_fmt yuv420p -c:v libx264 -an cinema.mp4
ffmpeg -i cinema.mp4 -f lavfi -i anullsrc=r=44100:cl=mono -c:v copy -c:a aac -t 6 quiet.mp4
```

On FFmpeg 6.1.1 the video-only test produced 144 frames at 480 × 270 under a 5 MiB budget. A 1 MiB budget triggered the 320 × 180 retry and preserved all frames. A 100,000-byte budget and a 61-second clip were rejected. Use two authorized viewers to compare pauses and seeks. Check that the viewer who leaves sound muted is unaffected by the other viewer's volume.
