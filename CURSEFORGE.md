# Simply Screens

Simply Screens adds configurable screen blocks that display local images and MP4 clips or images from the web in Minecraft. Build multi-block displays of any size, create synchronized screen networks across your world, and easily manage your media in game.

![A four-by-four screen displays a mountain lake between lanterns at Summit Lodge](https://raw.githubusercontent.com/UpperMoon0/Simply-Screens/59869a523456be70b9585b74842c713b745755d7/docs/assets/showcase/summit-lodge.png)

*Sixteen screen blocks form one continuous picture at Summit Lodge.*

## Features

- **Screen Block:** Select an image, download from the web, or upload from your computer to display on customizable screen blocks.
- **Dynamic Multi-Block Displays:** Place multiple screen blocks together in a rectangular shape (up to 64x64 blocks). The screen automatically connects, detects its structure, and stretches or scales the image across all connected blocks.
- **Synchronized Screen Networks:** Link multiple screens across your world using a shared **Screen ID** so all connected screens display the same image simultaneously.
- **Aspect Ratio Control:** Toggle between stretching the image to fill the screen or maintaining its original aspect ratio.
- **Ownership and Access:** Own displays and networks, trust players, transfer ownership, and choose separate view/control policies. Manage these settings under **Settings → Access**.
- **Screen Controllers:** Link a controller to a Screen ID or standalone/local-override display. Choose redstone pulse, analog slideshow selection, or continuous enable/blank; access rules still apply.
- **Optional ComputerCraft:** On supported builds, CC:Tweaked peripherals expose permission-checked image and slideshow automation. See the [Lua API](https://github.com/UpperMoon0/Simply-Screens/blob/main/docs/cc_api.md) for the supported target list.
- **Local Image Override:** Show different content on one linked display without changing the network. Aspect ratio remains local to each display.
- **Local MP4 clips** — Choose Gallery → + → From computer. Only the importer needs FFmpeg. Install it when prompted or use the offline companion. Clips up to 60 seconds loop muted by default. Seek, pause, restart or change speed for everyone and adjust positional sound for yourself. [Limits and setup](https://github.com/UpperMoon0/Simply-Screens/blob/main/docs/local-mp4.md)
- **Display settings** — Preview fit, zoom, position and captions. Display changes save automatically. Personal settings affect only your client.
- **Local File Uploads:** Upload PNG, JPEG, GIF and RGB/RGBA APNG images directly from your computer via an in-game file picker.
- **Safe Web Downloads:** Download images directly from URLs with built-in security protections.
- **Multiplayer Synchronized:** Fully server-authoritative and dedicated-multiplayer ready with client-side synchronization and robust cross-chunk structure recovery.

## Getting Started

1. Craft and place a **Screen** block on any wall, floor, or ceiling.
2. Expand the screen by placing additional screen blocks adjacent to it in a rectangle.
3. Right-click the screen to open its interface.
4. Upload an image from your computer, paste an image URL to download, or select an existing uploaded image from the list.
5. *(Optional)* Enter a **Screen ID** under **Settings → Linking** and click **Link** to sync this screen with other screens using the same ID.
6. Choose **Fit**, **Fill** or **Stretch** under **Settings → Display**.

Open **Settings → Display** to preview how the picture fits your wall. **Fit** keeps the entire image visible. **Fill** crops the edges to cover the wall. **Stretch** changes the proportions to match the screen.

![Display settings for Summit with a live preview, image fit, rotation, brightness and zoom](https://raw.githubusercontent.com/UpperMoon0/Simply-Screens/59869a523456be70b9585b74842c713b745755d7/docs/assets/showcase/display-settings.png)

## Sharing a display with FTB Teams

In **Settings → Access → Groups**, create a group and link it to your FTB party. Here, **Studio** follows the **Aurora** party. Under **Screen**, set control to **Trusted players** and grant **Editor** to **@Studio**. Members can then change the layout and playback. Leaving the party removes that grant.

![Studio follows the Aurora FTB party and lists its two current members](https://raw.githubusercontent.com/UpperMoon0/Simply-Screens/59869a523456be70b9585b74842c713b745755d7/docs/assets/showcase/ftb-group.png)

## Reading a display with CC:Tweaked

On supported builds, place a computer next to the screen’s anchor block. This lodge monitor reads the **Summit** network name from `simply_screen` with `getStatus()`. The computer also reads volume and range from a Simply Speakers block beside it.

![A CC:Tweaked monitor shows Summit below the wall display, alongside speaker volume and range](https://raw.githubusercontent.com/UpperMoon0/Simply-Screens/59869a523456be70b9585b74842c713b745755d7/docs/assets/showcase/cc-monitor.png)

## Supported Platforms

Choose the released file matching both your Minecraft version and loader. See the [controller and integration target matrix](https://github.com/UpperMoon0/Simply-Screens#screen-automation-and-target-support) for differences between native and standalone adapters. Not every target includes CC:Tweaked integration.

## Required Dependencies

- **PacketWeave**, at the compatible minimum declared by the selected Screens release, matching the Minecraft version and loader on clients and dedicated servers
- **Architectury API** matching your Minecraft version and loader, where required by the selected artifact (not the standalone legacy Forge build)
- **Fabric API** on Fabric
- **OpenUI MC**, matching the Minecraft version and loader and the selected Screens release's required minimum (clients only)

## Upgrading

Install the matching native PacketWeave jar on every client and server, and the compatible OpenUI jar on clients. Screens uses PacketWeave's public transfer API and does not bundle a second copy. **Check the selected release's dependency metadata and changelog for exact minimums and wire-protocol compatibility**; update Screens on both sides together. Back up the world, images, network registry and playlists before upgrading. Existing media and Screen IDs are preserved where supported; legacy ownerless displays/networks may require operator claims before editing. Private unused images cannot be downloaded by merely knowing their UUID. See the [access and recovery guide](https://github.com/UpperMoon0/Simply-Screens/blob/main/docs/network-access.md) for policy and backup details.

## Optional Sable integration

Sable is optional on compatible Fabric and NeoForge builds. Screens can operate on supported moving physics bodies; install the matching Sable build only if needed. The loader accepts versions at or above its declared minimum, but future Sable APIs are not automatically runtime-qualified. See the [compatibility policy](https://github.com/UpperMoon0/Simply-Screens#sable-compatibility).

## Shader image colors

Supported shader integrations preserve fully opaque image colors on the Iris/Oculus path while
retaining surrounding shader bloom. Complementary is tested with matching
Sodium/Embeddium and Extra stacks on the documented loader targets. Shader mods
remain optional; do not mix Fabric, Forge and NeoForge variants.

Semi-transparent/filtered edges remain shader-processed. Arbitrary depth changes,
geometric warps and later postprocessing are outside the guarantee. See the
[compatibility matrix and limits](https://github.com/UpperMoon0/Simply-Screens/blob/main/tools/shader/README.md).

## Configuration

For selected uploaders only, set `uploadPolicy=ALLOWLIST` with comma-separated `uploadAllowedUuids`. Exclusions in `uploadDeniedUuids` take priority. Use `urlImportAllowedUuids` and `urlImportDeniedUuids` for web images and refreshes. Admins can run `/screens imports reload` after editing and `/screens imports check <player>` to check an online player.

Settings are in `config/simply_screens.properties`. Important defaults:

- `uploadPolicy=OPERATORS` and `urlImportPolicy=OPERATORS` restrict both import paths to operators. Each accepts EVERYONE, OPERATORS, ALLOWLIST or DISABLED and takes precedence over its own legacy switch. Omitted policies use the old settings.
- `animations=false` keeps only the first frame of new animations.
- `disableUpload=false`: allow in-game client uploads
- `disableUrlDownload=false`: allow image imports from URLs
- `maxUploadSize=5242880`: 5 MiB per upload
- `maxUrlDownloadSize=10485760`: 10 MiB per URL import
- `maxImagesPerPlayer=256`: stored image count per player
- `maxStoragePerPlayer=536870912`: 512 MiB per player
- `maxStorageTotal=2147483648`: 2 GiB total storage
- `screenTickRate=100`: structure check interval in ticks
- `viewDistance=64`: rendering view distance
- `debugRendering=false`: rendering diagnostics

Server limits are authoritative. `disableDownload` and `maxDownloadSize` are not valid keys; use the URL-specific names above. See the [README configuration reference](https://github.com/UpperMoon0/Simply-Screens#configuration) for bounds.

## Documentation and support

- [User guide and target matrix](https://github.com/UpperMoon0/Simply-Screens#readme)
- [Release changelogs](https://github.com/UpperMoon0/Simply-Screens/tree/main/changelog)
- [Join the Discord community](https://discord.gg/4vD9WuT2As)
- [Report bugs on GitHub](https://github.com/UpperMoon0/Simply-Screens/issues)

### Optional guide

Install Patchouli for your Minecraft version and loader on the server and clients for the Simply Screens Guide. Find it in the creative tab or craft a book with an amethyst shard. Patchouli is optional; all screen features work without it.

## Slide playlists
Create named image playlists with per-slide duration and ordering. Play, pause, repeat or shuffle on linked screens; queue one-off slides or announce an image temporarily. The server keeps linked displays synchronized and preserves the playback offset across restarts. The new playlist and queue tabs follow Simply Speakers’ browsing and transport flow.
