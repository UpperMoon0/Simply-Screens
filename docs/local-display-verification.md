# Local display verification

Windows development clients connected to isolated Minecraft servers bound to loopback. The runs used temporary worlds and the repository's local dependencies. Individual checks ran as the changes were developed. The Sable run includes the relocation and overlay revocation fixes.

## Moving screens

Fabric 1.21.1 with Sable 2.0.7 and Companion 1.6.0. Select a background on a placed screen, add a publicly shared second image using `overlay UUID 0 0 35 35 100`, then use `sable assemble area X Y Z X Y Z` on the display. The original implementation left the image black when the block moved into sub-level storage.

| Before assembly | After settling | After making the overlay private |
|---|---|---|
| ![Original display](assets/overlay-before.png) | ![Moved display](assets/overlay-moved.png) | ![Overlay revoked](assets/overlay-private.png) |

The display fell one block and kept its background, layer and display identity. The registry reported one active location at the new sub-level coordinates. The previous loaded, empty coordinate was removed. Switching the layer to private cleared it while preserving the background. A private image was also rejected on initial assignment. This checks a single north-facing display. Rotating multiblocks and Create contraptions remain unverified.

## Operator changes and refresh

The server used OPERATORS for both file and URL imports. The automated test changed the connected player's operator status. The client received both capability changes on promotion and demotion. The server accepted the first of two chunks through its normal receive handler. After demotion the active transfer count went from one to zero, the pending URL grant was invalidated and submitting the remaining chunk did not publish a new image.

With the owner authorized, the refresh worker fetched [a public PNG in this repository](https://raw.githubusercontent.com/UpperMoon0/Simply-Screens/8b93c101b553ab67c4f1b65883129305540a0f44/docs/assets/settings-dark.png) over HTTPS. The existing asset changed in place and the client rendered the new contents. This checked the first scheduled fetch. Long-term polling and remote service outages were not simulated.

## Shader rendering

Fabric 1.21.1 with Iris 1.8.8, Sodium 0.6.13 and Complementary Reimagined r5.9.3. The client reported the pack active and showed the refreshed image on a placed display. This was a separate run from Sable. The pack logged warnings for unsupported variables. The full shader color and depth matrix is outside this smoke check.

![Refreshed image rendered with the shader pack](assets/refresh-shader.png)

## Additional native clients

| Loader | Result |
|---|---|
| Forge 1.12.2 | Joined, downloaded, decoded, registered texture, submitted geometry and passed the placed model and sprite checks. |
| Fabric and Forge 1.16.5 | Denied control remained on the title screen. Allowed fixture joined, downloaded, decoded, registered texture and submitted geometry. |
| Fabric and NeoForge 26.2 | Dedicated join and native UI smoke passed. |

The 1.16.5 clients used the local test service for development profiles. These checks do not establish real-account multiplayer eligibility. Geometry submission alone does not measure framebuffer pixels.

## MP4 sound

The audio path uses Simply Speakers' gain and fade code and the mono distance curve from revision 5f5621a. Run `python tools/check_speaker_audio.py ../Speakers` against a sibling checkout to check those functions and their shared tests. The two mods remain installable separately. Screens uses one bounded PCM buffer per active soundtrack because imported clips are at most one minute long.

Fabric 1.21.1 localhost checks used a synthetic MP4 and sampled OpenAL source state, pitch, gain and playback offset on the client. Selecting 25% volume started a source. Closing the screen and facing away kept it playing. Reloading the sound manager recreated the source and resumed at the video position. Server pause, play, 1.5× speed and restart followed the shared clock. Muting the Records category paused the source. Moving 22 blocks away paused it after the fade and returning resumed it. Selecting 0% released the source.

A second run assembled the display with Sable 2.0.7 before enabling sound. Its storage coordinates were outside hearing range. The selected display still had positive gain at the original world location. The server accepted transport controls from there, and sound recovered from a device reload. The unit tests cover moving and scaled poses and reject unresolved plots. This run did not test a moving vehicle or an installed Sound Physics mod. Source telemetry does not establish subjective audio quality.
