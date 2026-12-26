# Optional ComputerCraft integration (development)

This API is implemented in the 0.10.3 candidate on Fabric/Forge 1.20.1 and Fabric/NeoForge 1.21.1 only. Other targets have controller adapters but no CC peripheral registration. Native
compile and real Lua acceptance are required before advertising release support.

CC:Tweaked discovers only live screen anchors as `simply_screen`. All calls
run on the main server thread and reuse the anonymous ScreenApi authorization.
Public viewing and public control are separate. Computers cannot manage access,
claim networks, enumerate owner libraries or start an owner's saved playlist.
They may operate a preconfigured playback session if its control policy is
PUBLIC, and select legacy ownerless media only. No URL imports are exposed.

| Method | Result |
| --- | --- |
| getStatus() | Table with canControl, canView and network; public view adds image, playback, slide, offsetMillis, revision. Empty table for unavailable targets. |
| getNetwork() | Typed network/display content key or empty string. |
| getImage() | Visible current image UUID or empty string. |
| getLibrary() | Legacy public assets as id/name entries, only with public view and control. |
| getPlaylist() | Authorized legacy public slots (1-based) with id and durationMillis; private unused entries omitted. |
| setField(name, text) | Set title (64 characters), caption (96), panel style, panel status (48) or a [public image overlay](advanced-displays.md#image-overlays). See [station layout](advanced-displays.md#station-layout). Requires public view and control. Returns false for invalid input or more than one update per five ticks. |
| setImage(id) | Select public legacy image; empty string blanks/cancels playback. Returns boolean. |
| play(), pause(), stop(), next(), previous(), restart() | Transport on an existing playback session, returns boolean. |

Use display Settings for brightness and framing. The available events are screen_image_changed, screen_slide_changed,
screen_slideshow_started, screen_slideshow_paused, screen_slideshow_resumed,
screen_slideshow_stopped, screen_slideshow_completed. Arguments: attachment
name, content key, image UUID (empty when no longer publicly visible), 1-based
slot (zero when absent or redacted), revision. Delivery rechecks current view
policy and content key; no events for hidden networks.

```lua
local screen = assert(peripheral.find("simply_screen"), "No screen anchor")
local status = screen.getStatus()
assert(status.canControl, "Set Control to Public in the screen GUI")
assert(screen.setField("title", "Departures"))
sleep(0.5)
assert(screen.setField("caption", "Northbound 12:40"))
```

## Verifying the adapter

The Fabric 1.20.1, Fabric 1.21.1 and NeoForge 1.21.1 integrations target
CC:Tweaked 1.120.2. Forge 1.20.1 uses 1.109.2. Install CC:Tweaked separately
or use `-PscreensComputerCraft=true` for a matching development runtime.

After [staging the verified dependencies](requested-generations.md#verified-maven-dependencies),
run the two shared adapter suites from the repository root.

```sh
./gradlew :common-1.20.1:test --tests '*ComputerCraftLuaTest' \
          :common-1.21.1:test --tests '*ComputerCraftLuaTest'
```

These tests also run with `testAllVersions`. They execute Lua in Cobalt and
exercise CC:Tweaked's annotated method dispatch against the production
peripheral. They check playlist transport, access changes, suppression of
private events and rejection of stale or unloaded anchors. The world and
server thread are simulated.

For loader acceptance, start each supported loader with and without
CC:Tweaked. With it installed, attach a computer to a live screen anchor and
run the Lua example above against a public presentation. Without it installed,
confirm the screen still loads and its native controller works.
