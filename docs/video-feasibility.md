# Video feasibility decision

Keep live video disabled. Evaluate server-cached, silent MJPEG clips first. The Java ImageIO JPEG reader avoids additional native libraries across operating systems. Store a bounded frame index alongside a validated asset. Transfer once through PacketWeave, with receiver receipts, then deliver revision, server start tick, offset and playback state. A late viewer computes the current frame after buffering. Discard older revisions. A pause freezes the offset. Seek replaces it and clears the queued work. Loop modulo clip duration.

Live HLS or DASH would add manifest, redirect, per-segment validation, bitrate and reconnect handling. Direct client requests disclose viewers’ IP addresses. H.264 in MP4 offers lower bandwidth but requires codec and packaging review for each native platform. Do not ship a native dependency or remote playlist parser in this experiment.

## Reproduction

Run `java tools/video/VideoProbe.java` with Java 17. The probe uses 60 deterministic, noisy 320 by 180 JPEG frames at 10 fps, two independent worker decoders and a four-frame cache per viewer. Two simulated clients agreed on 193 paired samples per run, including late join, pause, seek, stale state, resume and loop. The harness waits on futures to verify output. A game render loop must poll completed work and retain the last good frame.

| Logical displays | Combined decodes | Median | p95 | Maximum |
|---|---:|---:|---:|---:|
| 1 | 159 | 3.03 ms | 3.68 ms | 9.40 ms |
| 36 | 159 | 2.43 ms | 3.62 ms | 4.95 ms |

One local run measured 2,018,483 encoded bytes per viewer. This works out to 2.69 Mbit/s per viewer over six seconds before packet overhead. Four RGBA frames would use 900 KiB per viewer, plus compressed bytes, decoder scratch and object overhead. One uploaded texture requires 225 KiB and about 2.2 MiB/s at 10 fps. These are calculated payload sizes. GPU, network and heap usage were not instrumented. Reusing one texture keeps decode count independent of physical screen size. Thirty-six visible 64 by 64 displays still add draw calls, geometry and fill cost.

## Release gate

Require two real clients on one supported loader, p95 drift within 100 ms, main-thread work below 2 ms per tick and no unbounded stalls. Start with two buffered frames and adapt to four. Drop stale frames under load and stop decoding when invisible. Limit one active stream per viewer initially. Reject oversized dimensions, frame counts, truncated indexes and invalid JPEG markers before allocating. Reuse server upload permissions, quotas, media ACLs and revocation. Disable remote video ingestion. Evict least-recently-visible clips under a hard budget, clear on disconnect, and fall back to a poster or slideshow for missing codecs, invalid input or opt-out. Require explicit server and client opt-in. Native testing and GPU profiling remain pending. Defer rollout tickets until those gates pass.
