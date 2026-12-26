# Local MP4 playback

## Play a clip

1. On the importing computer, install FFmpeg and check that `ffmpeg -version` works. Restart your launcher after changing PATH.
2. Open a screen, choose **Gallery → + → From computer**, then select a local MP4. Upload permission, available storage and the screen's edit policy apply. Wait for preparation, upload and buffering to finish. The original stays on your computer. Everyone authorized to view the clip receives a converted copy, including any soundtrack.
3. Select a saved MP4 in the gallery to play it again. The gallery footer controls that video. Playlists and Up next keep their own transport and slide timers.

| Control | What happens |
| --- | --- |
| Timeline or double arrows | Seek to a point or skip five seconds. Seeking while paused keeps the frame still. |
| Play or pause | Resume from the current frame. Play after the end starts over. |
| Stop or restart | Stop returns to the first frame and holds it. Restart plays from the beginning. |
| Repeat | Switch between looping and playing once. Once holds the last frame. |
| Speed | Cycle through 1×, 1.5×, 2× and 0.5×. Audio pitch changes with speed. |
| Muted | Click to cycle personal sound through 25%, 50%, 75%, 100% and muted. Silent means there is no decoded audio. |

Playback changes require control permission and apply to other viewers. One local soundtrack can be active at a time. It uses the default Java Sound output, independently of the Minecraft mixer, and stops when the screen is no longer rendered. Volume is session-only. Use clips you have permission to share.

## Size and troubleshooting

- Source limits are 60 seconds and 256 MiB. Converted clips must fit both the server upload limit (5 MiB by default) and a 16 MiB video cap. Detailed footage often reaches the byte limit first. Trim the clip if the smaller automatic encode also exceeds the budget.
- Import keeps the aspect ratio inside 480 × 270 at 24 fps and retries inside 320 × 180 at lower quality. Audio uses one 22.05 kHz channel. FFmpeg must support the source codec. Try H.264/AAC for compatibility.
- The first play includes uploading and downloading the entire converted clip. Keep the gallery open to see progress. Cached plays skip the transfer. Remote video URLs, live streams and external tracks are unsupported.
- Screen formatting can freeze animations. If a video appears stuck, check the animation pause setting, video transport and screen visibility. Clients and servers need the updated build.

## Implementation and tradeoffs

[WATERMeDIA](https://www.curseforge.com/minecraft/mc-mods/watermedia/files/9403473/additional-files) separates its FFmpeg binaries from its playback API. Simply Screens runs the uploader's FFmpeg only for local file selection. It forces the [MOV/MP4 demuxer](https://ffmpeg.org/ffmpeg-formats.html#mov_002fmp4_002f3gp), disables external data references and limits [input protocols](https://ffmpeg.org/ffmpeg-protocols.html) to files. The server and viewers never launch a decoder process for received data.

The internal SSV1 format stores a bounded JPEG index and optional PCM. Independent frames cost more transfer bytes than inter-frame compression but allow direct seeks without replaying from an earlier keyframe. Servers check the index, dimensions, scan structure and audio bounds. Clients decode a poster, then use two shared workers and a four-frame window. Each active display reuses a dynamic texture. The rolling window follows the world clock and drops obsolete frames under load, similar to [Unity's frame skipping for synchronization](https://docs.unity3d.com/ja/current/ScriptReference/Video.VideoPlayer-canSetSkipOnDrop.html).

The client limits resident encoded video to 48 MiB and keeps up to eight display buffers. World tick rate affects playback. Server saves retain the timeline on each anchor. Loaded linked anchors receive transport changes. Unloaded links, heavy texture churn, nonstandard frame rates, audio devices and low-TPS servers need additional testing.

## Local verification

A Fabric 1.21.1 dedicated server and two clients on the same Windows machine used a six-second H.264 test pattern with a silent AAC track. An isolated test harness called the gallery upload handler with a local path, then issued the normal control packets. Both clients observed the same pause, paused seek, resume, repeat, speed, stop and restart state changes. Screenshots showed changing world-space frames and the compact gallery footer. The output device opened successfully. Audible quality and physical file-picker input still need a manual check.

The probe sampled the displayed frame index at client tick end. Pairing nearest timestamps within 30 ms gave 591 pairs. The median difference was zero frames, p95 was two frames (83 ms of media time) and the maximum was four frames. This includes a 1.5× segment and intentional pauses. The first upload through to playable video took about 23 seconds on localhost. These are observations before the final queue cap and bulk pixel-read optimization. They do not measure GPU frame times, internet latency or the earlier HUD experiment's tick budget.

To generate the same source without third-party content, run these commands in a scratch directory.

```sh
ffmpeg -f lavfi -i testsrc2=size=640x360:rate=30 -t 6 -pix_fmt yuv420p -c:v libx264 -an cinema.mp4
ffmpeg -i cinema.mp4 -f lavfi -i anullsrc=r=44100:cl=mono -c:v copy -c:a aac -t 6 quiet.mp4
```

On FFmpeg 6.1.1 the video-only test produced 144 frames at 480 × 270 under a 5 MiB budget. A 1 MiB budget triggered the 320 × 180 retry and preserved all frames. A 100,000-byte budget and a 61-second clip were rejected. Use two authorized viewers to compare pauses and seeks. Check that the viewer who leaves sound muted is unaffected by the other viewer's volume.
