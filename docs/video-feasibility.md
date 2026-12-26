# Earlier video feasibility experiment

See [local MP4 playback](local-mp4.md) for the current draft. This page records the earlier HUD prototype and its proposed performance targets.

Keep live video disabled. Evaluate server-cached, silent MJPEG clips first. The Java ImageIO JPEG reader avoids additional native libraries across operating systems. Store a bounded frame index alongside a validated asset. Transfer once through PacketWeave, with receiver receipts, then deliver revision, server start tick, offset and playback state. A late viewer computes the current frame after buffering. Discard older revisions. A pause freezes the offset. Seek replaces it and clears the queued work. Loop modulo clip duration.

Live HLS or DASH would add manifest, redirect, per-segment validation, bitrate and reconnect handling. Direct client requests disclose viewers’ IP addresses. H.264 in MP4 offers lower bandwidth but requires codec and packaging review for each native platform. Do not ship a native dependency or remote playlist parser in this experiment.

## Reproduction

Run `java tools/video/VideoProbe.java` with Java 17. The probe uses 60 deterministic, noisy 320 by 180 JPEG frames at 10 fps, two independent worker decoders and a four-frame cache per viewer. Two simulated clients agreed on 193 paired samples per run, including late join, pause, seek, stale state, resume and loop. The harness waits on futures to verify output. A game render loop must poll completed work and retain the last good frame.

| Logical displays | Combined decodes | Median | p95 | Maximum |
|---|---:|---:|---:|---:|
| 1 | 159 | 3.03 ms | 3.68 ms | 9.40 ms |
| 36 | 159 | 2.43 ms | 3.62 ms | 4.95 ms |

One local run measured 2,018,483 encoded bytes per viewer. This works out to 2.69 Mbit/s per viewer over six seconds before packet overhead. Four RGBA frames would use 900 KiB per viewer, plus compressed bytes, decoder scratch and object overhead. One uploaded texture requires 225 KiB and about 2.2 MiB/s at 10 fps. These are calculated payload sizes. GPU, network and heap usage were not instrumented. Reusing one texture keeps decode count independent of physical screen size. Thirty-six visible 64 by 64 displays still add draw calls, geometry and fill cost.

## Fabric 1.21.1 development experiment

The optional fixture in tools/video draws a silent 320 by 180 synthetic clip at 10 fps in the HUD of two real Minecraft clients. It runs only against 127.0.0.1 on port 25575. Each viewer generates the same JPEG sequence locally. Vanilla day-time packets provide the clock, allowing the server to pause and seek. The fixture exercises late joining, background JPEG decoding, dynamic texture upload and drawing. It does not measure PacketWeave media transfer, world geometry, shader costs or the proposed revision protocol.

Use a separate disposable offline development world bound to loopback. Build from a trusted Fabric client launch plan produced by tools/prepare_live_games.gradle. Place the resulting development jar in each test client's mods directory. Keep the fixture out of release jars.

```sh
python tools/video/build_fixture.py /path/to/runLiveJoinTestClient /path/to/fixture.jar
```

Set the time to 1200. Join with two different usernames, starting the second after the first logs SSVIDEO. Once both are playing, run these console commands, waiting ten seconds before the first command, four seconds after each pause and seek, then twelve seconds after resuming.

```
gamerule doDaylightCycle false
time set 6090
gamerule doDaylightCycle true
gamerule doDaylightCycle false
time set 23000
```

The last command stops the fixture clients. Stop the server and run `python tools/video/measure.py client-a.log client-b.log`. The script pairs samples within 30 ms on the same machine. Drift uses the shorter distance around the loop. At discontinuities one client can still show the previous frame for a tick. The timing includes scheduling and texture uploads after the first frame appears. It excludes logging, HUD draws, driver completion and initial allocation. It measures tick samples, including idle ticks.

The initial per-pixel render-thread copy reached 27.90 ms and 7.91 ms on the two clients. Both paused at frame 6, sought to frame 45 and looped after resuming. Across 614 pairs, p95 drift was 100 ms. At seek the largest observed frame difference was 2.1 seconds of clip time. Moving pixel conversion to a worker allows the render thread to copy the completed native buffer in one operation. Only one decode can be outstanding per client.

In the worker-copy run the second client joined 25 seconds later. Both paused on frame 43 and held frame 45 after the seek. They resumed and looped. Across 619 pairs, p95 and maximum observed differences were both 100 ms. The seek covered only two frames in this run, so the smaller maximum does not prove that larger seeks converge faster.

| Client | Samples | p95 tick work | Maximum | Samples above 2 ms |
|---|---:|---:|---:|---:|
| First | 1106 | 0.109 ms | 5.51 ms | 1 |
| Late join | 619 | 0.119 ms | 10.19 ms | 1 |

The synchronization target passed in this local test. Both clients exceeded the strict 2 ms work budget. Keep the feature disabled. Profile stalls with GPU fences and a fixed large seek before expanding scope.

## Release gate

Require two real clients on one supported loader, p95 drift within 100 ms, main-thread work below 2 ms per tick and no unbounded stalls. Start with two buffered frames and adapt to four. Drop stale frames under load and stop decoding when invisible. Limit one active stream per viewer initially. Reject oversized dimensions, frame counts, truncated indexes and invalid JPEG markers before allocating. Reuse server upload permissions, quotas, media ACLs and revocation. Disable remote video ingestion. Evict least-recently-visible clips under a hard budget, clear on disconnect, and fall back to a poster or slideshow for missing codecs, invalid input or opt-out. Require explicit server and client opt-in. World-space testing and GPU profiling remain pending. Defer rollout tickets until those gates pass.
