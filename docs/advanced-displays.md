# Advanced displays

## In-game controls

Right-click a display to open the editor. In **Settings → Display**, choose the fit, rotation, mirrors, brightness, opacity and zoom. These changes save automatically. Scroll for the caption. The preview stays in view.

Press **K** for the dashboard. Choose a target to show content, control a slideshow or edit a network schedule. Replacing a schedule uses your own media and playlists. Applying a layout requires visiting the display.

Use **[Settings → Access](network-access.md)** for screen roles, team membership, sharing a single item or changing access in bulk. Screen control and library sharing are independent.

Open **Tools** in the sidebar or the top navigation. At smaller sizes use the page selector below the navigation.

| Page | What to do |
| --- | --- |
| Templates | Name the current layout and choose **Save layout**. At another screen, choose **Preview**, then **Apply layout** and confirm. Preview again if the target changed. |
| Layers | Add a title, choose a panel side and set its text, colors and font. Choose a public overlay by thumbnail. Set its position, size and opacity in percent, then choose **Save layers**. |
| Schedule | Link a Screen ID in **Settings → Linking** first. With scheduling access, pick day and night images, playlists or a blank screen. Save the program, then add recurring slots or start a temporary announcement. Editing the day and night choices keeps the slots. |
| Refresh | Choose your still image. Enter a public HTTPS image URL and an interval of 300–86400 seconds. Use Refresh now for a manual check. Check status shows the last successful check this session. The server's URL policy applies. |
| Organize | Rename an item or choose Category or Tags, enter the replacement and select up to 16 owned items. Review and confirm. Check the updated count. |

The **Gallery** search includes names, tags, categories, owner IDs, media IDs and sources. Sort by name, newest, owner or category. The three-dot menu on your own items opens Refresh or Organize directly. Use matching client and server builds.

## Administration

Set these values in `config/simply_screens.properties` and run `/screens imports reload`. See [per-player restrictions](../README.md#per-player-import-permissions).

```properties
uploadPolicy=OPERATORS
urlImportPolicy=DISABLED
animations=true
```

Each policy accepts EVERYONE, OPERATORS, ALLOWLIST or DISABLED. Without an explicit setting, the corresponding legacy switch (`disableUpload` or `disableUrlDownload`) maps true to DISABLED and false or missing to EVERYONE. A malformed value denies that path. Operator changes update the existing capability flags. Display access and permission to introduce media are separate. Administrators can still provision files and their metadata in the world image directory. Use matching client and server builds. Gallery entries now include category and tags. List requests can carry an owner edit. The aspect packet carries bounded operation and value strings.

## Rotate or mirror one display

In Settings → Display choose a clockwise quarter turn, then mirror horizontally or vertically in the rotated image. Fit, Fill or Stretch uses the new dimensions before zoom, positioning and cropping. Text and layers stay upright. Defaults restores the original orientation. The preview and finished display use the same layout. Linked displays keep independent layouts and no new upload is required. In a format command append r0, r1, r2 or r3 with optional x and y before pause. For example, r1x turns 90 degrees then flips horizontally.

## Reuse a layout

For the command shortcut, stand within editing range. Save a nearby display, then preview it at a different target. The preview lists the settings and gives a confirmation command. Copy the code from that preview in place of CODE. A changed layout requires a fresh preview.

~~~
/screentemplate save lobby 10 64 8
/screentemplate list
/screentemplate rename lobby arrival
/screentemplate preview arrival 12 64 8
/screentemplate apply arrival 12 64 8 CODE
/screentemplate delete arrival
~~~

Append overwrite to save if the name already exists. Use up to 32 templates per player and world. Names use up to 24 letters, digits, underscores or hyphens. The original block can be removed. Applying a layout keeps the target media, link, dimensions, ownership and access. Missing or nonpublic overlays prevent application.

## Two billboards, one source

Link two displays using the same ID in Settings > Linking and select an image in Gallery. In Settings > Display choose Fill, set brightness to 80%, opacity to 95% and zoom to 120%. Open Position and set Vertical to 0% to crop toward the top. Each physical screen saves its own changes automatically. Reset all restores Fit, clears the caption and resets the sliders and freeze switch. It leaves other layers intact.

Fit shows the whole image at 100% zoom. Fill crops it and Stretch changes the proportions. Zero brightness or opacity blanks the output. Advanced accepts the equivalent `cover 80 95 120 50 0` with Apply. Zoom ranges from 100 to 400 and the other numeric values range from 0 to 100.

Use the title operation with /screenstyle for a top banner. Use Caption for a literal line of up to 96 characters over an existing image. On Brigadier targets a nearby controller can use `/screenstyle 10 64 8 caption Northbound 12:40` or `/screenstyle 10 64 8 format contain 100 100 100 50 50 pause`. Java callers can use ScreenApi.configureDisplay with a live player on the server thread. Each anchor accepts one update per five ticks. The bottom caption uses a contrasting background. No markup is evaluated. Formatted output is composited off-thread at up to 1024 pixels on the longer edge, with no new server asset. Leave formatting unset for full native resolution.

GIF and 8-bit RGB/RGBA APNG loop on game time at most 10 fps, with a 1024 by 1024 canvas limit, 120 frames and 4,194,304 total canvas pixels. Pause shows frame zero. Server `animations=false` applies to new imports. The client retains at most 32 MiB of decoded sequences alongside the texture cache. Over-budget sequences fall back to a still. Formatted variants use the original renderer and geometry. Shader packs and moving Sable bodies still need visual verification.

## Station layout

Use an existing authorized image as the background. A side panel covers half of it, so pan the subject toward the other half. These commands set the side, background RGB, text RGB, typeface and three independent lines. Wait at least five game ticks between changes.

```
/screenstyle 10 64 8 panel right 102030 FFFFFF mono
/screenstyle 10 64 8 title Northbound
/screenstyle 10 64 8 status 12:40
/screenstyle 10 64 8 caption Platform 3
```

The side accepts left or right and the typeface accepts mono or sans. Status appears only on a panel. Use `panel -` to return to the banner layout. Operators can copy the complete layout with the bulk copy command below. The target keeps its own media. The panel uses local logical fonts and accepts no file paths or remote resources.

## Image overlays

To add a logo, first select a background, then choose a second image shared publicly in the gallery. Replace LOGO below with its image UUID.

```
/screenstyle 10 64 8 overlay LOGO 5 5 25 25 85
/screenstyle 10 64 8 overlay -
```

The five numbers are left, top, width, height and opacity percentages. The example places a 25% by 25% logo near the upper left at 85% opacity. Width, height and opacity must be positive. The rectangle must fit on the display. The second command clears the overlay. ComputerCraft can use `setField("overlay", spec)` or an empty value to clear it. The display's control permissions and five-tick update limit still apply.

Each layout accepts one independently positioned overlay. It uses the first frame of the second asset, above the transformed background and below the text. The brightness and opacity controls apply to the whole composition. A missing overlay leaves the underlying content visible. Removing public access invalidates connected caches and clears the layer on loaded screens. Unloaded screens check it when they return. This cannot recall copies already downloaded.

## Gallery commands

Use the three-dot menu on an owned image to rename, move, tag or share it. Use a player UUID, public or private to choose access. On Brigadier targets use `/screenlibrary find date` to see up to 20 accessible UUIDs. Sort by name, date, owner or category. An optional trailing query searches names, tags, categories, owner, source and ID. Substitute actual UUIDs below.

```
/screenlibrary name IMAGE Station board
/screenlibrary tags IMAGE railway departures
/screenlibrary category IMAGE Transport
/screenlibrary share IMAGE PLAYER
/screenlibrary share IMAGE private
/screenlibrary confirm-category A,B Transport
/screenlibrary find category railway
```

Only owners edit records. Sharing grants library selection, never deletion. Reopen the gallery after editing. Prefix multi-image edits with confirm- and supply up to 16 IDs. Edits preserve UUIDs.

### Recipients and groups

Add up to 16 grants to each entry. A UUID adds one player. A name beginning with @ adds a group belonging to the owner. Each owner can have 32 groups with 32 players each. Membership changes affect every entry shared with that group. Revoking a direct grant leaves any group grant in place. Access lists show the recipients and the combined set of players. Display viewing rules still apply separately.

~~~
/screenlibrary group crew add PLAYER
/screenlibrary group crew list
/screenlibrary share IMAGE @crew
/screenlibrary share IMAGE PLAYER
/screenlibrary access IMAGE
/screenlibrary revoke IMAGE PLAYER
/screenlibrary group crew remove PLAYER
/screenlibrary revoke IMAGE @crew
~~~

Public and private replace the entire list. Set a public entry to private before adding individual grants. Revocation stops future downloads and rechecks transfers in progress. It cannot recall files already copied.

## Periodic refresh

An owner may use `/screenlibrary refresh IMAGE 900 https://example.org/board.png` for an existing PNG, JPG or JPEG entry and `/screenlibrary refresh IMAGE off` to stop. Only still PNG and JPEG responses are accepted. The server keeps the gallery UUID and backing format. It converts between formats when necessary and flattens transparency onto black for JPEG. Invalid, animated, oversized or over-quota replacements leave the previous image intact. Remote video is unsupported. Use public, credential-free paths only. Commands and world properties can be read by server administrators. Query strings, redirects, nonstandard ports, chunked bodies and non-HTTPS sources are refused. Sources must support HTTP/1.0 with Content-Length. Each request checks the resolved address, connects to that IP and verifies the TLS hostname. ETags and byte comparison avoid unnecessary transfers. Failed refreshes retain the last good image and back off with jitter. Four sources per owner, 64 per world and intervals of 300 to 86400 seconds are allowed. Under OPERATORS the owner must be online and still an operator. Deletion cancels the source.

## Schedule a station board

Players with scheduling access can program a Screen ID using Minecraft overworld time. Replace DAY and NIGHT with image UUIDs, blank or playlist/UUID for an owned playlist. A named program replaces the previous program for that network.

```
/screenprogram Station weekday 12000 DAY NIGHT
/screenprogram Station slot peak 1000 4000 10 IMAGE
/screenprogram Station slot overnight 23000 1500 20 NIGHT
/screenprogram Station status
/screenprogram Station remove peak
/screenprogram Station announce 600 IMAGE
/screenprogram Station off
```

Add up to 16 daily slots after creating the day/night program. Start is inclusive, end exclusive, both in 0–23999. An earlier end wraps through midnight. Higher priority wins (−100 to 100), then the lexicographically first case-sensitive slot name. Reuse a name to update it. Slots override the day/night fallback and announcements override slots. Status forecasts the next scheduled change assuming normal clock speed. A new base program clears the slots.

Day starts at 0, night at the chosen tick. A temporary announcement expires after the specified number of game ticks, then the current phase starts. Manual and controller changes last until the next transition. Restart reconciles the current phase, skipping missed transitions. Removing a schedule leaves the current content in place. Up to eight of 256 programs are checked every ten ticks. Execution rechecks the author’s scheduling and library access without loading chunks.

## Operator recovery

Use `/screens list 1` and `/screens info Station` to inspect owner, policies, revision, slide and asset. MISSING_ASSET means the metadata or backing image is absent. Select an accessible replacement. Use `/screens display minecraft:overworld 10 64 8` to check a loaded anchor, then `/screens reconcile Station` to refresh loaded members without deleting media. `/screens health` reports pending uploads, processing bytes, policies and failed refreshes. It omits URLs.

```
/screens bulk set Station,Square IMAGE
/screens bulk play Station,Square OWNER,PLAYLIST
/screens bulk pause Station,Square
/screens bulk resume Station,Square
/screens bulk confirm-clear Station,Square
```

Use `/screens anchors 1` to list registered coordinates and display UUIDs. Append a filter such as `active`, `offline`, a dimension, an owner UUID or an image UUID. A record describes the last registered anchor. Check stale coordinates with the display command.

If the display command reports STALE_ANCHOR and empty=true, verify the dimension and position before appending `confirm-forget UUID` to that same command. The server rechecks the UUID, loaded chunk, air block and absence of a block entity. Only the coordinate is removed. The display, access rules, network and media remain intact.

Use physical UUIDs for these operations. Copy takes formatting and text from a loaded anchor. Format requires loaded targets. Confirm-relink moves registered displays to an existing network, clears local override and reconciles offline displays when loaded.

```
/screens bulk copy DISPLAY1,DISPLAY2 SOURCE
/screens bulk format DISPLAY1,DISPLAY2 cover 70 100 125 50 50
/screens bulk confirm-relink DISPLAY1,DISPLAY2 Station
```

Settings > Display > Advanced shows the local image state, texture count, cache size and queued reads. DECODE_FAILED means the client could not decode the cached asset. Check that the original image meets the dimension and format limits before reimporting it.

Batches accept up to 16 comma-separated IDs without spaces. Each target commits independently and reports success or rejection. Use the normal commands for IDs containing spaces. Classic Forge 1.12 has a separate command adapter. Use this page as a guide when Patchouli is unavailable.

### Copies and moves

A pasted anchor gets an independent identity if the original is still present. A cross-dimension paste or a move from a registered, unloaded source also gets a separate identity so editing the new wall cannot change an unseen original. The server does not load the source chunk. To retain the existing link during a move, keep the original chunk loaded and remove the original before placing the moved display.
