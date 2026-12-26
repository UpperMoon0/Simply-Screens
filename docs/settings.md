# Settings ownership audit

Audited Config, both Fabric config handlers, the renderer and block-entity ticking.

| Setting | Owner and interface |
| --- | --- |
| Screen render distance | Personal; screen Settings > Personal, 8-512 blocks. Applies immediately to all screens for you. |
| Theme | Personal; existing header theme toggle. |
| Fit, brightness, opacity, zoom, position, freeze and caption | Settings > Display. Changes preview locally and save together on this screen for everyone with viewing access. |
| Screen ID and local image override | Settings > Linking. Managers can link by ID, detach or temporarily show a different image. |
| Video volume | Settings > Personal or the video player. Volume is local to the selected screen and clip and starts muted. |
| View/control policies, ownership and trusted players | Settings > Access. The server enforces these permissions. |
| screenTickRate | Server structure-reconciliation interval; administrator configuration. |
| disableUpload, disableUrlDownload | Server upload/download policy; administrator configuration. |
| maxUploadSize, maxUrlDownloadSize | Server transfer limits; administrator configuration. |
| maxImagesPerPlayer, maxStoragePerPlayer, maxStorageTotal | Server storage quotas; administrator configuration. |
| debugRendering | Diagnostic draw logging, not a visual preference; remains mod configuration. |

Render distance is now saved with the existing personal UI preferences, not generated as a
mod-config option. An old viewDistance value is imported once without rewriting other server
policy values. Existing personal values win. Theme and unknown preference keys are preserved.
The renderer uses this local preference; changing it does not change visibility permissions,
other players' settings or the server's chunk view distance. The slider is available to read-only users.
