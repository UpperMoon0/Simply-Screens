# Simply Screens

A Minecraft mod that adds configurable screen blocks capable of displaying images from local files or the web, supporting dynamic multi-block structures and synchronized screen networks.

The client interface requires **OpenUI MC** on clients, with a compatible build for the selected Minecraft version and loader. Dedicated servers do not require OpenUI; Fabric checks the dependency during client startup. Use the selected release's dependency metadata for the required minimum version.

[![CurseForge downloads](https://cf.way2muchnoise.eu/1188741.svg)](https://www.curseforge.com/minecraft/mc-mods/simply-screens)

![A four-by-four screen displays a mountain lake between lanterns at Summit Lodge](docs/assets/showcase/summit-lodge.png)

*Sixteen screen blocks form one continuous picture at Summit Lodge.*

## Local MP4 clips

Choose **Gallery → + → From computer** and select an MP4. If needed, choose **Install FFmpeg** when prompted. The game verifies the download and continues with your clip. You can also use the optional offline companion. Viewers and dedicated servers only need compatible mod builds. Clips play on the screen and loop muted by default. The gallery footer has a timeline, playback controls and personal volume. Audio follows the screen in 3D and respects Minecraft’s Master and Jukebox/Note Blocks sliders. Use [the video guide](docs/local-mp4.md) for limits and troubleshooting.

## Sable compatibility

Sable integration is optional on supported Fabric and NeoForge builds. Check the selected release's compatibility notes and dependency metadata for tested Sable/Companion combinations; future releases are not implicitly runtime-qualified. Sable is not required for ordinary screens.

## Features

- **Screen Blocks:** Display customizable images in-game on wall, floor, or ceiling mounts.
- **Dynamic Multi-Block Scaling:** Combine multiple screen blocks in any rectangle (up to 64x64) — the display automatically adapts and spans across all blocks.
- **Synchronized Screen Networks:** Group screens using a **Screen ID** to display identical media in real-time across your server.
- **Display controls** — Preview Fit, Fill or Stretch, rotate or mirror the picture, adjust brightness, opacity, zoom and position, freeze motion or add a caption in Settings > Display.
- **Ownership and Access:** Own standalone displays and networks, trust players, transfer ownership, and configure separate viewing/content-control policies in Settings. Management and relinking stay with owners and operators.
- **Server-Side Screen API:** Actor-aware Java API for network discovery, image selection and slideshow transport, plus logical image/playback events. See [integration documentation](docs/screen-api.md).
- **Operator Commands:** Use `/screens` or `/simplyscreens` for networks, images, playback controls, multi-dimension loaded-display inspection, and troubleshooting.
- **Local Image Overrides:** Let an individual linked display show different content while keeping its aspect ratio and the rest of the network independent.
- **In-Game Media Management:**
  - Upload PNG, JPEG, GIF and RGB/RGBA APNG images directly from your computer via an in-game file dialog.
  - Download images from web URLs with built-in SSRF and security filtering.
  - Browse, select, and manage server-stored images in the screen GUI.
- **Optional In-Game Guide:** Install Patchouli to get a Simply Screens guide in the creative tab, or craft it with a book and an amethyst shard. Covers images, links, display settings, and access. Screens also works without Patchouli.
- **Display tools** — Open [Tools](docs/advanced-displays.md) to preview templates, compose layers, schedule a linked screen, share with groups, refresh a still image or organize several items at once.
- **OpenUI Interface:** Responsive gallery, keyboard-friendly controls, removal confirmation, and a persisted live light/dark theme.
- **Security & Hardening:**
  - Server-authoritative distance, permission, and ownership validation.
  - DNS/IP-level SSRF filtering against private, loopback, or cloud-metadata destinations.
  - Per-player upload concurrency and rate limits, bounded processing queues, and full image decode checks.
  - Atomic registry operations with automated `.bak` backups and crash recovery.

## Screen automation and target support

Craftable controllers can be linked to a network Screen ID or individual standalone/local-override display. Rising edges trigger configured pulse actions; analog selection and continuous enable/blank are separate modes. Permission and target availability are revalidated even while the redstone signal is unchanged. Recovery does not replay a missed pulse.

| Minecraft / loader | Controller implementation | Optional CC:Tweaked peripheral |
| --- | --- | --- |
| Forge 1.12.2 | Legacy adapter | No |
| Fabric / Forge 1.16.5 | Legacy adapter | No |
| Fabric / Forge 1.20.1 | Native | Yes |
| Fabric / NeoForge 1.21.1 | Native | Yes |
| NeoForge 26.1.2 | Native | No |
| Fabric / NeoForge 26.2 | Generated modern adapter | No |

Implementation availability is not live acceptance. See [controller behavior](docs/screen-automation-design.md), [Lua API](docs/cc_api.md) and [target verification](docs/requested-generations.md). CC is optional and not bundled.

## Installation and upgrades

Install the artifact matching **both** your Minecraft version and loader. The following mods are required:

- **PacketWeave**, matching the selected Screens release, Minecraft version and loader, on the client **and** dedicated server. Check the release's enforced dependency minimum.
- **Architectury API**, matching the same Minecraft version and loader, on both sides where required by the selected artifact (not the standalone legacy Forge build).
- **Fabric API** on Fabric.
- **OpenUI MC**, at the compatible minimum declared for the selected Screens build, on clients.

Download the matching native PacketWeave jar from its [release assets](https://github.com/UpperMoon0/PacketWeave/releases) or approved [CurseForge files](https://www.curseforge.com/minecraft/mc-mods/packetweave/files). Do not substitute the development-only API/core jar for a native loader jar. The correct minimum is defined by the mod's loader metadata and the release changelog; a missing or incompatible dependency must be resolved before launching.

Before upgrading, back up the world, `simply_screens_images`, screen registry, configuration, and `screen_playlists.dat` (including its backup when present). Preserve existing media, Screen IDs, ownership and playlists; older data is migrated by the mod where supported. Legacy unowned networks and blank-ID displays may require an operator claim before editing. Install the **same Screens release on every client and server**, together with that release's required native dependencies: media packet formats are not universally compatible across releases. See the [release changelogs](changelog/) for release-specific migration steps and [ownership, migration, and recovery](docs/network-access.md) before changing permissions or restoring data.

## Shader compatibility

Fully opaque screen image pixels retain their source RGB after Iris/Oculus shader
processing, while the original world image can still contribute surrounding bloom.
Shader mods are optional. Use the loader-specific Sodium/Embeddium, Iris/Oculus
and Extra combinations in the [tested shader matrix](tools/shader/README.md).
Complementary Reimagined is covered by real framebuffer tests on all five targets.

Semi-transparent and filtered edge pixels keep the shader's existing appearance
to avoid double blending. Packs that rewrite depth, warp geometry, or apply later
postprocessing can exceed this guarantee. The precise contract, empirical glow
controls and reproducible development setup are documented in the matrix above.
Patchouli is optional. Install the matching loader/version on the server and clients to use the guide; see [guide integration and development setup](docs/patchouli.md).

## Getting Started

1. Craft and place a **Screen** block.
2. Build larger displays by placing screen blocks adjacent to each other in a rectangle.
3. Right-click any block in the screen to open the management GUI.
4. Upload an image, download from a URL, or choose a saved image from the list.
5. (Optional) Set a **Screen ID** to link screens together.

Open **Settings → Display** to preview how the picture fits your wall. **Fit** keeps the entire image visible. **Fill** crops the edges to cover the wall. **Stretch** changes the proportions to match the screen.

![Display settings for Summit with a live preview, image fit, rotation, brightness and zoom](docs/assets/showcase/display-settings.png)

## Sharing a display with FTB Teams

In **Settings → Access → Groups**, create a group and link it to your FTB party. Here, **Studio** follows the **Aurora** party. Under **Screen**, set control to **Trusted players** and grant **Editor** to **@Studio**. Members can then change the layout and playback. Leaving the party removes that grant.

![Studio follows the Aurora FTB party and lists its two current members](docs/assets/showcase/ftb-group.png)

## Reading a display with CC:Tweaked

On supported builds, place a computer next to the screen’s anchor block. This lodge monitor reads the **Summit** network name from `simply_screen` with `getStatus()`. The computer also reads volume and range from a Simply Speakers block beside it.

![A CC:Tweaked monitor shows Summit below the wall display, alongside speaker volume and range](docs/assets/showcase/cc-monitor.png)

## Development & Building

The requested legacy and newer-generation ports are standalone native projects. Build them with the **matching Maven PacketWeave and OpenUI artifacts** defined by [the dependency lockfile](tools/requested-dependencies.lock.json) and their native target instructions. See [native port builds and verification levels](docs/requested-generations.md). Dependency minimums for existing and requested release targets must also follow their loader metadata; do not assume an earlier Screens release has identical requirements.

Simply Screens uses Architectury Loom for the maintained Fabric/Forge/NeoForge targets and standalone Gradle projects for requested native ports. Use the JDK and toolchains specified by the selected target's build files, then [stage the verified Maven binaries](docs/requested-generations.md#verified-maven-dependencies) before running these commands.

```bash
python3 tools/build_openui.py --verify-only
./gradlew testAllVersions --no-daemon
./gradlew build --no-daemon
```

The public Maven core is a compile-only dependency for production. Game launches require the matching standalone PacketWeave mod in the game's mods directory. For a Gradle development launch, alternatively pass `-PpacketweaveRuntimeJar=/absolute/path/to/the-native.jar`; do not also install the same jar in `mods`.

See [TESTING.md](TESTING.md) for source/JVM contracts, missing/incompatible dependency checks, real client/server joins, and visual evidence.

### Supported Minecraft Versions

See the [controller and integration target matrix](#screen-automation-and-target-support) for all ten configured builds. Select the released artifact matching your Minecraft version and loader; configured targets are not proof of runtime qualification.

## License

Simply Screens is licensed under the [GNU General Public License version 3 only](LICENSE) (GPL-3.0-only). Earlier MIT releases retain their original license. Third-party components retain their own licenses.

## Media transport

Screens calls the **standalone PacketWeave** public API for bounded upload/download transfers across supported targets. Screens jars contain neither a public nor a relocated copy of that API. This avoids split packages and gives every consuming mod one runtime library. Screens retains native packet registration, screen permissions, image validation, metadata, and storage policy.

The release lock, loader minimum and required CurseForge dependency must stay aligned. Publish matching native artifacts before releasing Screens.

The media packet format can change between Screens releases; upgrade clients and servers together. PacketWeave's shared outbound scheduler limits active media sends and advances bounded chunks on **receiver receipts**, preventing pending file transfers from monopolizing gameplay traffic. Receivers enforce byte/session bounds, reject stale, duplicate or malformed packets, and release state on failure, expiry or disconnect. Uploads remain bound to the authenticated sender, world and original screen position. Download failures use a short bounded retry cooldown rather than retaining the full in-flight timeout.

Client image bytes are decoded before atomic cache publication. The final publication check is synchronized with invalidation and peer changes so an obsolete worker cannot restore an invalidated or disconnected image. UI/texture ownership stays on the game thread; file work uses bounded workers. See [testing guidance](TESTING.md) and the [current release notes](changelog/) for implementation and compatibility details.

## Configuration

Edit `config/simply_screens.properties`; server limits remain authoritative. Names and defaults below match `Config.java`:

| Key | Default | Meaning |
|---|---:|---|
| `viewDistance` | `64` | View distance; clamped to 8–512 |
| `screenTickRate` | `100` | Structure check interval in ticks; clamped to 1–72,000 |
| `uploadPolicy` | legacy or EVERYONE | Local files. EVERYONE, OPERATORS, ALLOWLIST or DISABLED |
| `urlImportPolicy` | legacy or EVERYONE | Remote imports and refreshes. Independent of files |
| `animations` | true | Set false to flatten new animations at import |
| `disableUpload` | `false` | Disable uploads from client files |
| `disableUrlDownload` | `false` | Disable server image imports from URLs |
| `debugRendering` | `false` | Enable rendering diagnostics |
| `maxUploadSize` | `5242880` | Upload bytes; 5 MiB |
| `maxUrlDownloadSize` | `10485760` | URL import bytes; 10 MiB |
| `maxImagesPerPlayer` | `256` | Stored images per player; clamped to 1–1,024 |
| `maxStoragePerPlayer` | `536870912` | Stored bytes per player; 512 MiB |
| `maxStorageTotal` | `2147483648` | Total stored bytes; 2 GiB |

Each explicit policy overrides its legacy boolean. Invalid values deny that operation. For a public server, set both policies to `OPERATORS`, or set both to `DISABLED` to allow only provisioned media. Existing images retain their access rules.

Press **K** to open the dashboard. Use **[Settings → Access](docs/network-access.md)** for screen permissions, teams and media sharing.

See [advanced displays](docs/advanced-displays.md) for formatting, captions, gallery sharing, refresh, scheduled playback, troubleshooting and examples.

Both transfer-size limits are clamped to 1 KiB–100 MiB. The properties are `disableUrlDownload` and `maxUrlDownloadSize`; `disableDownload` and `maxDownloadSize` are not recognized configuration keys.

### Per-player import permissions

To let selected players upload files without giving them operator privileges, put these settings in `config/simply_screens.properties` on the server. Replace the example UUID with a player UUID from your server.

```properties
uploadPolicy=ALLOWLIST
uploadAllowedUuids=12345678-1234-4234-8234-123456789abc
uploadDeniedUuids=
urlImportPolicy=DISABLED
urlImportAllowedUuids=
urlImportDeniedUuids=
```

The first three keys govern files. The last three govern web images and refreshes. Use comma-separated full UUIDs. **EVERYONE** keeps access open except for denied players. **OPERATORS** includes operators and listed players. **ALLOWLIST** requires an entry for each uploader, even operators. **DISABLED** blocks everyone. Denials override grants, even for operators. An invalid UUID list disables that operation. Omitting the policy uses the legacy setting. Use authenticated player UUIDs for these lists. A list alone does not enable a disabled feature.

Admins can run `/screens imports` for policy names and list counts, `/screens imports check <player>` for an online player, and `/screens imports reload` after saving the file. A missing or unreadable file on manual reload disables both operations. Startup defaults remain unchanged. Import rights are separate from media ownership and playback permissions. Restricted URL refreshes use the owner’s UUID. Operator status requires the owner to be online.

### OpenUI on clients and dedicated servers

OpenUI MC is required on clients only. Dedicated servers can run without it.
On Fabric, the client requirement is checked before client initialization; missing or
incompatible OpenUI versions produce an installation error before the UI loads.
Forge and NeoForge declare the dependency with `side="CLIENT"`.

### Personal display settings

Open a screen and choose **Settings > Personal** to change screen render distance
(8-512 blocks). It applies immediately to all screens for you, saves on this device, and works
without screen-management permissions. Existing mod-config values are imported once. Server
visibility policies still apply. See [the settings audit](docs/settings.md) for all configuration options.

## Named slide playlists

Open a screen and use a gallery image's **…** menu to add it to a saved playlist. In **Playlists**, choose or create a list, then select **Start** to display it. Drag slide rows to reorder them; each slide's menu changes its duration (1–86400 seconds) or removes it.

Playlists and Up next show slideshow controls. Gallery switches to video controls for an MP4. Settings hides the transport while editing. Slideshow actions include Previous/Next slide, Start/Pause/Resume/Stop slideshow, Restart current slide, Loop (off/all slides/current slide), and Slide order (saved/random). The header identifies the displayed image and elapsed slide time. The toolbar is a single row of buttons; distinct 64x64 mode icons show loop off/all/current and saved/random order, with hover tooltips explaining each mode. Saved edits and deletion leave the current slideshow unchanged; select **Start** to display your edits.

**Up next** lists temporary 10-second slides added with **Show next** or **Add temporary slide**. These appear before the next saved slide and do not change the saved playlist. **Show now** temporarily displays an image immediately, then returns to the interrupted slide, timer and paused state. During that image, **Return to slideshow** ends it early.

A removed image is removed from saved and running references. An image that cannot be decoded shows the existing error texture until its slide duration expires.

Linked screens use one authoritative content timeline, even with all their chunks unloaded. A local override has its own timeline. World saves preserve slide timers, temporary slides, loop settings and slide order; server downtime does not advance them. Normal autosave checkpoints are every five seconds, with immediate persistence on commands and clean shutdown. Selecting a static gallery image discards that display/network's previous slideshow. Ownership transfer discards resumable timelines belonging to that access group. Other access changes preserve playback but immediately govern future control and image downloads.

Playlists are private to their creator (64 lists, 256 slides each). Starting a slideshow or showing temporary images requires current screen control permission and image-library access; sharing a visible display never grants ownership of its media. Upcoming-image prefetch uses the same current tracking/view checks as display downloads and does not expose library names. Prefetch is capped at two images per viewer per two-second batch, each at most 8 MiB encoded. Client GPU cache is capped at 32 textures/128 MiB and a single decoded image at 16 megapixels.

### Sable compatibility policy

Sable is an **optional** integration. Loader metadata declares a minimum required Sable version, not a major-version ceiling. The adapter uses the pinned Sable Companion API; loader acceptance alone does not certify future Sable API or gameplay behavior. Test plot/sublevel transforms against newer Sable releases before claiming runtime support.
