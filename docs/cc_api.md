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
| setImage(id) | Select public legacy image; empty string blanks/cancels playback. Returns boolean. |
| play(), pause(), stop(), next(), previous(), restart() | Transport on an existing playback session, returns boolean. |

No brightness setter is advertised until #19 implements a supported per-display
formatting API. Events: screen_image_changed, screen_slide_changed,
screen_slideshow_started, screen_slideshow_paused, screen_slideshow_resumed,
screen_slideshow_stopped, screen_slideshow_completed. Arguments: attachment
name, content key, image UUID (empty when no longer publicly visible), 1-based
slot (zero when absent or redacted), revision. Delivery rechecks current view
policy and content key; no events for hidden networks.

```lua
local screen = assert(peripheral.find("simply_screen"), "No screen anchor")
local status = screen.getStatus()
assert(status.canControl, "Set Control to Public in the screen GUI")
assert(screen.next(), "No configured presentation")
```

Build dependency pins follow the inspected Simply Speakers implementation:
Fabric 1.20.1 and 1.21.1 / NeoForge 1.21.1 1.120.2; Forge 1.20.1 1.109.2.
CC is compile-only in release builds, never bundled; use
`-PscreensComputerCraft=true` for the matching optional development runtime.
There is no integration registration on other targets. Test both CC present
and absent on each supported loader using central Jenkins.
