# Screen automation implementation (issues #14 and #18)

This is a stacked development change on PR #42, not a released feature. The
parent includes the Sable dependency fix and migration to central Jenkins.

## Inspected references

* [Simply Speakers](https://github.com/UpperMoon0/Simply-Speakers) at
  `a8c9b85aaa7d89db242dbc73c284f1ccaaa62adf`:
  [controller block](https://github.com/UpperMoon0/Simply-Speakers/blob/a8c9b85aaa7d89db242dbc73c284f1ccaaa62adf/common-1.21.1/src/main/java/com/nstut/simplyspeakers/blocks/RedstoneControllerBlock.java),
  [block entity](https://github.com/UpperMoon0/Simply-Speakers/blob/a8c9b85aaa7d89db242dbc73c284f1ccaaa62adf/common-1.21.1/src/main/java/com/nstut/simplyspeakers/blocks/entities/RedstoneControllerBlockEntity.java),
  [coordinator](https://github.com/UpperMoon0/Simply-Speakers/blob/a8c9b85aaa7d89db242dbc73c284f1ccaaa62adf/common-1.21.1/src/main/java/com/nstut/simplyspeakers/blocks/entities/ControllerCoordinator.java),
  [Lua API](https://github.com/UpperMoon0/Simply-Speakers/blob/a8c9b85aaa7d89db242dbc73c284f1ccaaa62adf/docs/cc_api.md).
* [MC-Modding-Src](https://github.com/UpperMoon0/MC-Modding-Src) (private reference,
  no vanilla source copied). Reviewed BaseEntityBlock for 1.20.1, 1.21.1 and
  26.1.2; 1.20.1 retains partially obfuscated member names, 1.21.1 introduces
  the codec hook, 26.1.2 uses newer signatures. Use matching native APIs rather
  than copying one adapter across all versions.
* [CC:Tweaked](https://github.com/cc-tweaked/CC-Tweaked): inspected IPeripheral,
  LuaFunction, ForgeComputerCraftAPI and Fabric PeripheralLookup; source branches
  mc-1.20.x and mc-1.21.x. Speakers uses Fabric lookup, Forge provider and
  NeoForge capability registration. Its pinned runtime matrix is Fabric
  1.20.1/1.21.1 1.120.2, Forge 1.20.1 1.109.2, NeoForge 1.21.1 1.120.2.
* [OpenUI-MC](https://github.com/UpperMoon0/OpenUI-MC) is the existing GUI dependency.
* [NsTut-CICD](https://github.com/UpperMoon0/NsTut-CICD), central Jenkins migration
  PR #1104; no repository-local GitHub Actions.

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
* Preserve old save formats and native ten-target build/smoke coverage. New
  capability-dependent tests must run via central Jenkins.
* Brightness and other per-display formatting are tracked by #19; do not
  advertise a setter before the underlying supported formatting API exists.
