# Screen automation implementation (issues #14 and #18)

## Invariants

The existing ScreenControlService, ScreenApi and ScreenEvents are authoritative.
A computer is anonymous, never operator; do not inherit Speakers' owner-library
access. Public control is not public viewing or management. Every event must
recheck current visibility and the live anchor/content key. Do not disclose
private future playlist entries, private library assets, or owner credentials.
Use server-thread scheduling for all native state reads and writes.

A controller stores its configuring actor UUID server-side, never a client
operator flag. Recheck the current ACL and media permissions on every action.
Never create unknown targets or force-load chunks. Configure only from a
nearby permitted player; bind physical targets to stable display IDs, not a
replacement block at the same coordinate. Resolve linked-network conflicts
at server tick end, across dimensions, deterministically. First observation
after placement/load/retarget is a baseline. Continuous overrides must be
transient (not destructive changes to persisted manual presentation).

## Implementation scope and acceptance gates

* Controller block/item/entity, recipes/assets, OpenUI editor, bounded packets
  and persistence are implemented for Fabric/Forge 1.20.1, Fabric/NeoForge
  1.21.1 and NeoForge 26.1.2. Native compilation and in-game acceptance remain open.
* Rising-edge transport, image/preset selection, analog slots and continuous
  enable/blank are implemented. Multiple enable gates are ORed; blank wins.
  Blanking masks output without modifying the selected image or pausing playlists.
  Physical targets require a standalone display or local override.
* Optional CC registration code on four modern loader combinations;
  no mandatory CC linkage or bundled CC jars; no claims of support on versions
  without verified compatible APIs. Actual Lua runtime exercises attach/detach,
  public vs protected targets, event redaction, transport and server restart.
* Brightness and other per-display formatting are tracked by #19; do not
  advertise a setter before the underlying supported formatting API exists.
