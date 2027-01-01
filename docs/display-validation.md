# Display validation

## Playback under load

Run the common build with JDK 21, then run `tools/video/measure-load.ps1` with FFmpeg on PATH. The [raw results](../tools/video/display-load.csv) were collected on Windows with a Ryzen 7 7700, JDK 17 for the probe, FFmpeg 6.1.1, a 512 MiB heap and concurrent build activity. Each input is a silent three-second test pattern at 320×180 and 24 fps. The script varies the hue for distinct clips and imports all 32 through Mp4Import before sampling. The first display uses a 6×4 formatted layout. Each case polls at 60 Hz for eight seconds, loops, seeks to 500 ms halfway through, closes buffers and checks for live frames after one second.

The client keys buffers by physical anchor even for shared content. The probe uses the same eight-buffer admission ceiling. **Both 32-display cases fail full admission.** Only eight were exercised in those rows. No requested frame was missed for a whole frame interval on admitted buffers. No decoded frame remained live after closing. Maximum circular lag against the desired frame reached 458 ms including seek. This is a single-process result.

The percentiles measure time spent polling all admitted buffers per iteration. Heap includes the fixtures and unreclaimed allocations. Queue depth is sampled after polling. RGBA MiB counts decoded pixels at four bytes per pixel. Actual GPU uploads, frame time, network bytes and inter-client drift require a live run.

### Live acceptance still required

Use a dedicated server and two packaged clients at 960×720 with the same camera, graphics settings and render distance. Record revision, loader, CPU, GPU, driver, heap and network delay. Hold the scene for 60 seconds after a 10-second warmup with 1, 8 and 32 visible anchors, each with the same clip and again with distinct clips. Include one 6×4 display and a separate bank behind the camera. Join the second viewer at 15 seconds, pause at 20, seek at 25, resume at 30 and reconnect at 45. Repeat at 100 ms round trip. Unload the scene and measure again after 10 seconds.

Record frame intervals and upload bytes at the renderer, decoder queue, dropped frames, heap and native memory. Pair viewer samples within 30 ms on the same host, measuring circular distance around the clip. Report p50/p95/p99 frame times, worst frame, steady drift and seek recovery separately. Proposed pass criteria are full admission, p95 below 33.4 ms, p99 below 50 ms, fewer than 1% missed frames after warmup, p95 steady drift below 100 ms, recovery within one second, no sustained queue saturation and no retained scene buffers. Keep failed samples.

## Shader and Sable captures

Use the [shader stack and chart](../tools/shader/README.md) and record the versions loaded by the client. Create a separate directory for each build and mode. For example, run `python tools/display_matrix.py captures.json --target fabric-1.21.1 --mode combined` once inside the checkout with an unused output path. The command creates a checklist. It does not launch a game.

Use vanilla and shader modes for the five targets in visual_cases.py. The sable and combined modes apply only to Fabric and NeoForge 1.21.1 with Sable and Companion installed. Confirm the shader pack is active in shader modes and that the assembly is moving in Sable modes. Record unsupported combinations separately.

For each facing and size use the same asymmetric chart, then a caption, an off-center overlay and a transparent version over a checkerboard. Run GIF, APNG and the generated MP4 with a visible moving marker. At 8 blocks from center, capture the fixed camera, assembly, translation and yaw, disassembly and chunk reload where applicable. Use the same camera and body transforms across modes. Include the camera position, yaw, pitch, body transform and ticks in pose. Record at least three distinct consecutive capture paths per case at 960×720, spaced 150 ms apart. Inspect the continuous sequence for missing edge pixels, flicker, duplicate images and stale frames. Set each defect flag to true if present or false only after review.

Run `python tools/display_matrix.py captures.json` to check evidence completeness. A complete manifest alone cannot prove visual correctness. Keep original frames and failed comparisons. No live captures are included here.

## External paste

With two clients, record Minecraft, loader, Axiom and mod builds. Compare a hand-built 3×2 chart with a paste in a second chunk. Record whether the editor includes tile data. Repeat with and without it, replace the anchor, reload the chunk and compare both viewers. Each tile must cover one unique sixth of the picture. With no media data, assign the chart before comparing. Change the copied layout and check the original independently. Also move a display with the source chunk unloaded and confirm the operation never loads that chunk. The automated tests exercise NBT reapplication, relative anchor coordinates and UV partitioning. They do not reproduce Axiom itself.
