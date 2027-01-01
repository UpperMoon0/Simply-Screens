# Ownership, media access, and network state

This guide describes the shared ownership, network access and media permissions model. For upgrade-specific compatibility changes, consult the selected release's changelog.

## Settings

Open **Settings → Access** at a display or press **K** and choose a target in the dashboard. Check the screen or network name and **Your access** before changing anything. The dashboard key can be rebound in Minecraft's controls.

- **Screen** shows the owner, current permissions and separate viewing and control policies. For a team of editors, leave viewing Public, set control to Trusted players, then use Find to select a player or @group. Choose Editor, review the change and confirm. Public control gives everyone playback and layout access. A Viewer role cannot narrow that.
- **Media** lets you share one library item with players or groups. Review everyone who has access before revoking a grant. Another group can still grant access. Making an item public clears its grants.
- **Groups** lets you manage members manually or follow a Minecraft team or an available FTB party. Create a new group to follow a team. Existing manual groups keep their members. Minecraft membership tracks online players by team name, so reusing a team name also reuses its grants. Group changes affect every screen and item that uses the group.
- **Bulk** changes access for up to 16 of your items at once. Review the selection before confirming.

### Optional FTB Teams integration

With FTB Teams and its dependencies installed, join or create a party. In **Groups**, open a new group name and choose **Follow FTB Teams** beside the party name. Review and confirm. Select that group on Screen, Media or Bulk. The binding stores the party UUID. Renaming the party or joining another one cannot redirect the grant.

Membership comes from the server's party roster. Joining or leaving changes the next permission check. An invitation alone grants nothing. Use Refresh to inspect the current members. If the party is deleted or FTB Teams is unavailable, the binding grants no access. **Unlink team** clears membership across every grant to that group. The empty group remains available for manual members. Other direct grants and public policies still apply.

### Screen roles

| Role | What it grants under Trusted players |
| --- | --- |
| Viewer | View the display |
| Controller | View, change content and control playback |
| Editor | Controller rights plus layout and scheduling |
| Manager | Editor rights plus policy, trusted list and linking management |

View and control policies apply independently. Management remains available to Managers even when a policy restricts their viewing or playback. Only the owner and operators can assign roles or transfer ownership. Transferring clears roles and trusted players. Direct and group roles combine using the highest role. Assigning an individual role replaces that player's legacy trust entry. Legacy trusted players retain editor rights under Trusted players. To remove those rights, use **Manage** beside Trusted players.

A newly placed screen belongs to its placer. Operators can claim an unowned legacy display from Screen. Use an online name, a known player name or a UUID for offline players. A stale edit reloads the current settings. Use **Settings → Linking** at the block to change its network.

| Policy | Who can use the selected permission |
| --- | --- |
| PUBLIC | Everyone; anonymous automation may use explicitly public control |
| TRUSTED | Owner, operators, trusted players and roles that cover the selected action |
| OWNER_ONLY | Owner and operators |
| OPERATORS | Operators only; non-OP owners cannot view/control under this policy, but retain access management |

Both mods use the same labels: **Public**, **Trusted players**, **Owner only**, and **Operators only**. Operators have administrative access in every mode. Owner only includes the operator override; Operators only excludes non-OP owners from the selected viewing/control permission. Owners can always change access policies or transfer ownership to recover from this restriction. Selecting a mode never grants OP status.

Viewing defaults to PUBLIC; content control defaults to OWNER_ONLY. Trust membership only applies when the corresponding policy is TRUSTED. Trusted content control allows selecting the caller's media and using upload/import, without granting access management or relinking. Physical display edits require a nearby player who can interact with the block. Aspect ratio stays local to the physical display. A manager can enable **Local image override** to change one linked display without changing the shared image; disabling it rejoins the network's current image.

Network ownership and library ownership are separate. Showing an image on a public screen permits viewers receiving that screen's chunk to fetch those displayed bytes. It does not list or grant selection/deletion rights to the owner's unused library. Merely possessing an image UUID does not authorize a download. Owners may download their own media; operators may inspect media; legacy ownerless library assets retain their existing public treatment. Authorization is checked before queuing and on the server thread before every outgoing chunk. Disconnect, dimension change, chunk untracking, removal/replacement of the display, content change, or access revocation blocks subsequent unauthorized chunks. Bytes already delivered to a client cannot be recalled.

The media index contains loaded tiles only and is maintained on load, content/link changes, and removal. A download examines references for the requested image and validates the exact loaded tile and vanilla chunk tracking; it neither scans world chunks nor loads chunks to obtain authorization. Child tiles can authorize viewing when their anchor is unloaded. These checks use actual chunk tracking, including for Sable displays; no coordinate-only distance approximation grants media access.

## Upgrade and recovery

Keep the world, image directory, old registry JSON files, and configuration. On first startup, legacy named images and ownership are imported into `screen_networks.json`. Existing owned networks retain their owner and image. Legacy records without owners remain publicly viewable but require an operator to claim before editing; this also applies to historical blank-ID displays. Newly placed player displays belong to their placer. Copied block items also place fresh, blank displays; item data cannot inherit another display’s identity, network link, or private image. Automation placement is unclaimed and does not inherit an operator/player identity.

The versioned network store is authoritative for selected media, ownership, trusted players, policies, and revisions. The legacy network record keeps its STATIC metadata for save compatibility. A separate validated `screen_playlists.dat` stores saved libraries and authoritative playback offsets, queue, shuffle order and announcements, keyed by the same content identity. Playback transitions reconcile the network’s selected image; no block-entity clock drives the slideshow. Per-display identity, local override, aspect ratio and geometry remain in block-entity saved data. Linked displays synchronize the shared media across dimensions and reconcile loaded data from the authoritative record; a deliberately blank network is not repopulated by an old tile. Splits inherit access settings and current content but receive independent physical identities and stop following the original network once their loaded structure is resolved. Detaching a display preserves its physical identity so unloaded tiles reconcile with the detached state. Screens with different owners or access settings do not automatically merge.

Writes use a temporary file and atomic replacement where available, retaining `.bak`. A persistence error rolls the in-memory mutation back. A corrupt primary is recovered from a validated backup. If both new files are unreadable, startup fails closed instead of silently replacing permissions with legacy defaults. Preserve both files and restore a known-good world backup before retrying. Recovery from `.bak` restores that snapshot's state, including its permissions. Downgrading after changing access settings is unsupported; restore the corresponding pre-upgrade world backup instead.

## Integration boundary

Player packets derive actor identity and operator status from the connection. Content mutations, relinks and access edits use `ScreenAccessService` and the shared `ScreenNetworkService`; anonymous automation has no implicit owner or operator rights. Snapshots expose immutable trusted sets. Manager snapshots include trust membership; other nearby requests receive redacted snapshots. Internal structure/import/deletion reconciliation methods are not a supported public mod API. Integrations should use the supported [Screen API and lifecycle events](screen-api.md).

## Verification

`testAllVersions` runs the shared migration/recovery/permission suite and version-specific native adapter tests. Coverage includes private UUID requests being rejected before file/worker scheduling, tracked public displays, chunk untracking/unload, stale tile instances, dimension/disconnect changes, policy revocation, distinct library/control/manage permissions, invalid/stale mutations, ownership transfer, local selection, foreign relinks, and detach behavior. Existing loader joins, production packaging, framebuffer and shader workflows remain required release checks. Those runtime workflows complement the mocked service tests; they are not a two-human multiplayer permission test.
