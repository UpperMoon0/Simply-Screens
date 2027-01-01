package com.nstut.simplyscreens;

import com.nstut.simplyscreens.ScreenNetworkService.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ScreenNetworkServiceTest {
    final UUID owner = UUID.randomUUID(), friend = UUID.randomUUID(), stranger = UUID.randomUUID(), image = UUID.randomUUID();
    final Actor admin = new Actor(stranger, true), user = new Actor(owner, false), trusted = new Actor(friend, false);
    final String key = ScreenNetworkService.network("station");
    ScreenNetworkService create() {
        var service = new ScreenNetworkService(); assertTrue(service.createOwned(key, owner, image)); return service;
    }
    @Test void accessRefreshDistinguishesEditorFromControllerButIgnoresContentRevisions() {
        var network = create();
        var state = network.snapshot(key);
        var editor = new ScreenAccessSnapshot(key, state, false, true, false, Map.of(), 0,
                true, true, true, true, false, false, new String[0], new String[0]);
        var controller = new ScreenAccessSnapshot(key, state, false, true, false, Map.of(), 0,
                true, true, false, false, false, false, new String[0], new String[0]);
        assertFalse(controller.sameAccess(editor));
        assertTrue(network.select(key, user, UUID.randomUUID(), 0));
        var updated = new ScreenAccessSnapshot(key, network.snapshot(key), false, true, false, Map.of(), 0,
                true, true, true, true, false, false, new String[0], new String[0]);
        assertTrue(updated.sameAccess(editor));
    }

    @Test void groupRolesSurviveRestartAndRevokeOnBothDisplayAndLibrary(@TempDir Path root) throws Exception {
        com.nstut.simplyscreens.helpers.DisplayLibrary.load(root);
        var groups = com.nstut.simplyscreens.helpers.DisplayLibrary.get();
        groups.group(owner, "crew", "add " + friend);
        var s = new ScreenNetworkService();
        s.init(root, Map.of(), Map.of());
        assertTrue(s.createOwned(key, owner, image));
        assertTrue(s.access(key, user, 0, "VIEW", "TRUSTED"));
        assertTrue(s.access(key, user, 1, "CONTROL", "TRUSTED"));
        assertTrue(s.access(key, user, 2, "ROLE", "@crew VIEWER"));
        assertTrue(s.allowed(key, trusted, Permission.VIEW));
        assertFalse(s.allowed(key, trusted, Permission.CONTROL));
        assertTrue(s.access(key, user, 3, "ROLE", "@crew CONTROLLER"));
        assertTrue(s.allowed(key, trusted, Permission.CONTROL));
        assertFalse(s.allowed(key, trusted, Permission.EDIT));
        assertFalse(s.allowed(key, trusted, Permission.SCHEDULE));
        assertTrue(s.access(key, user, 4, "ROLE", "@crew EDITOR"));
        var restored = new ScreenNetworkService();
        restored.init(root, Map.of(), Map.of());
        assertTrue(restored.allowed(key, trusted, Permission.EDIT));
        assertTrue(restored.allowed(key, trusted, Permission.SCHEDULE));
        assertFalse(restored.allowed(key, trusted, Permission.MANAGE));
        UUID fork = restored.forkDisplay(key, image);
        assertTrue(restored.allowed(ScreenNetworkService.display(fork), trusted, Permission.EDIT));
        assertTrue(com.nstut.simplyscreens.helpers.DisplayLibrary.includes(owner.toString(), "@crew", friend.toString()));
        groups.group(owner, "crew", "remove " + friend);
        for (Permission permission : Permission.values()) assertFalse(restored.allowed(key, trusted, permission));
        assertFalse(com.nstut.simplyscreens.helpers.DisplayLibrary.includes(owner.toString(), "@crew", friend.toString()));
    }

    @Test void managerCanSetPoliciesButOnlyPrincipalCanDelegateOrTransfer() {
        var s = create();
        assertTrue(s.access(key, user, 0, "ROLE", friend + " MANAGER"));
        assertTrue(s.allowed(key, trusted, Permission.MANAGE));
        assertTrue(s.access(key, trusted, 1, "CONTROL", "TRUSTED"));
        assertFalse(s.access(key, trusted, 2, "TRANSFER", stranger.toString()));
        assertFalse(s.access(key, trusted, 2, "ROLE", stranger + " MANAGER"));
        assertTrue(s.access(key, user, 2, "TRANSFER", stranger.toString()));
        assertTrue(s.snapshot(key).roles().isEmpty());
        assertFalse(s.allowed(key, trusted, Permission.MANAGE));
    }

    @Test void linkedTeamIsLiveAndFixedToIdentity(@TempDir Path root) throws Exception {
        com.nstut.simplyscreens.helpers.DisplayLibrary.load(root);
        var groups = com.nstut.simplyscreens.helpers.DisplayLibrary.get();
        var members = new HashSet<UUID>();
        com.nstut.simplyscreens.helpers.DisplayLibrary.roster(id -> "Minecraft/build".equals(id) ? members : Set.of());
        groups.bind(owner, "crew", "Minecraft/build");
        assertThrows(IllegalArgumentException.class, () -> groups.group(owner, "crew", "add " + friend));
        members.add(friend);
        assertArrayEquals(new String[]{friend.toString()}, groups.members(owner, "crew"));
        members.clear();
        assertEquals(0, groups.members(owner, "crew").length);
        assertThrows(IllegalArgumentException.class, () -> groups.unlink(owner, "crew", "Minecraft/other"));
        groups.unlink(owner, "crew", "Minecraft/build");
        assertEquals("", groups.team(owner, "crew"));
        assertEquals(0, groups.members(owner, "crew").length);
        assertFalse(com.nstut.simplyscreens.helpers.DisplayLibrary.includes(owner.toString(), "@crew", friend.toString()));
    }

    @Test void recoveryCannotForgetAReplacementOrOtherLocation() {
        var s = create();
        var id = UUID.randomUUID();
        s.registerAnchor("old", id);
        s.registerAnchor("new", id);
        assertFalse(s.forgetAnchor("old", UUID.randomUUID()));
        assertEquals(id, s.displayAt("old"));
        assertTrue(s.forgetAnchor("old", id));
        assertFalse(s.forgetAnchor("old", id));
        assertNull(s.displayAt("old"));
        assertEquals(id, s.displayAt("new"));
        assertEquals(image, s.snapshot(key).image());
    }

    @Test void detachPreservesPhysicalIdentityAndAdvancesItsExistingRevision() {
        var s = create();
        UUID id = UUID.randomUUID();
        String physical = ScreenNetworkService.display(id);
        assertTrue(s.createOwned(physical, stranger, null));
        State previous = s.snapshot(physical);
        assertTrue(s.access(key, user, 0, "TRUST", friend.toString()));
        assertTrue(s.access(key, user, 1, "VIEW", "TRUSTED"));
        s.detachDisplay(id, key, image);
        State detached = s.snapshot(physical);
        assertEquals(owner, detached.owner());
        assertEquals(Set.of(friend), detached.trusted());
        assertEquals(Policy.TRUSTED, detached.view());
        assertEquals(image, detached.image());
        assertTrue(detached.revision() > previous.revision());
        assertFalse(s.access(physical, user, previous.revision(), "VIEW", "PUBLIC"));
        assertEquals(image, s.snapshot(key).image());
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(Policy.class)
    void accessModesMatchSpeakerPermissionsAndKeepManagementRecoverable(Policy policy) {
        var s = create();
        assertTrue(s.access(key, user, s.snapshot(key).revision(), "TRUST", friend.toString()));
        for (Permission permission : new Permission[]{Permission.VIEW, Permission.CONTROL}) {
            assertTrue(s.access(key, user, s.snapshot(key).revision(), permission.name(), policy.name()));
            assertEquals(policy != Policy.OPERATORS, s.allowed(key, user, permission));
            assertEquals(policy == Policy.PUBLIC || policy == Policy.TRUSTED, s.allowed(key, trusted, permission));
            assertEquals(policy == Policy.PUBLIC, s.allowed(key, new Actor(stranger, false), permission));
            assertEquals(policy == Policy.PUBLIC, s.allowed(key, Actor.automation(), permission));
            assertTrue(s.allowed(key, admin, permission));
        }
        assertTrue(s.allowed(key, user, Permission.MANAGE));
        assertTrue(s.allowed(key, admin, Permission.MANAGE));
        assertFalse(s.allowed(key, trusted, Permission.MANAGE));
        assertFalse(s.allowed(key, Actor.automation(), Permission.MANAGE));
    }
    @Test void operatorsOnlyRejectsOwnerContentChangesButOwnerCanRestoreOwnerOnly() {
        var s = create();
        assertTrue(s.access(key, user, 0, "CONTROL", "OPERATORS"));
        State restricted = s.snapshot(key);
        assertFalse(s.select(key, user, null, restricted.revision()));
        assertEquals(restricted, s.snapshot(key));
        assertTrue(s.select(key, admin, null, restricted.revision()));
        assertTrue(s.access(key, user, s.snapshot(key).revision(), "CONTROL", "OWNER_ONLY"));
        assertTrue(s.select(key, user, image, s.snapshot(key).revision()));
    }

    @Test void separatesViewingControlManagementAndAutomation() {
        var s = create();
        assertTrue(s.allowed(key, Actor.automation(), Permission.VIEW));
        assertFalse(s.allowed(key, Actor.automation(), Permission.CONTROL));
        assertFalse(s.allowed(key, trusted, Permission.CONTROL));
        assertTrue(s.access(key, user, 0, "TRUST", friend.toString()));
        assertTrue(s.access(key, user, 1, "CONTROL", "TRUSTED"));
        assertTrue(s.allowed(key, trusted, Permission.CONTROL));
        assertFalse(s.allowed(key, trusted, Permission.MANAGE));
        assertFalse(s.access(key, trusted, 2, "TRANSFER", friend.toString()));
        assertFalse(s.allowed(key, Actor.automation(), Permission.CONTROL));
    }
    @Test void viewAndControlPoliciesAreIndependentAndRevocable() {
        var s = create();
        assertTrue(s.access(key, user, 0, "VIEW", "OWNER_ONLY"));
        assertFalse(s.allowed(key, trusted, Permission.VIEW));
        assertTrue(s.access(key, user, 1, "CONTROL", "PUBLIC"));
        assertTrue(s.allowed(key, Actor.automation(), Permission.CONTROL));
        assertFalse(s.allowed(key, Actor.automation(), Permission.VIEW));
        assertFalse(s.allowed(key, Actor.automation(), Permission.MANAGE));
        assertTrue(s.allowed(key, admin, Permission.MANAGE));
    }
    @Test void trustedUsersCanSelectButCannotGrantPermissions() {
        var s=create(); s.access(key,user,0,"TRUST",friend.toString()); s.access(key,user,1,"CONTROL","TRUSTED");
        assertTrue(s.select(key,trusted,null,2));
        assertNull(s.snapshot(key).image());
        assertFalse(s.access(key,trusted,3,"TRUST",stranger.toString()));
        assertTrue(s.access(key,user,3,"UNTRUST",friend.toString()));
        assertFalse(s.select(key,trusted,image,4));
    }
    @Test void staleWritesAndNoOpSelectionCannotAdvanceOrOverwriteState() {
        var s=create();
        assertTrue(s.select(key,user,image,0)); assertEquals(0,s.snapshot(key).revision());
        assertTrue(s.select(key,user,null,0));
        assertFalse(s.select(key,user,image,0));
        assertFalse(s.access(key,user,0,"CONTROL","PUBLIC"));
        assertNull(s.snapshot(key).image()); assertEquals(1,s.snapshot(key).revision());
    }
    @Test void ownershipTransferClearsFormerTrustAndManagement() {
        var s=create(); s.access(key,user,0,"TRUST",stranger.toString());
        assertTrue(s.access(key,user,1,"TRANSFER",friend.toString()));
        assertTrue(s.snapshot(key).trusted().isEmpty());
        assertFalse(s.allowed(key,user,Permission.MANAGE));
        assertFalse(s.allowed(key,user,Permission.CONTROL));
        assertTrue(s.allowed(key,trusted,Permission.MANAGE));
    }
    @Test void ownershipTransferCannotExceedTheRecipientsNetworkLimit() {
        var s = create();
        assertTrue(s.access(key, user, 0, "TRUST", stranger.toString()));
        for (int i = 0; i < ScreenRegistryHelper.MAX_SCREEN_IDS_PER_PLAYER; i++)
            assertTrue(s.createOwned(ScreenNetworkService.network("friend-" + i), friend, null));
        State before = s.snapshot(key);
        assertFalse(s.access(key, user, before.revision(), "TRANSFER", friend.toString()));
        assertEquals(before, s.snapshot(key));
        assertTrue(s.allowed(key, user, Permission.MANAGE));
        assertFalse(s.allowed(key, trusted, Permission.MANAGE));
    }
    @Test void ownershipTransferCanFillTheRecipientsLastNetworkSlot() {
        var s = create();
        for (int i = 0; i < ScreenRegistryHelper.MAX_SCREEN_IDS_PER_PLAYER - 1; i++)
            assertTrue(s.createOwned(ScreenNetworkService.network("friend-" + i), friend, null));
        assertTrue(s.access(key, user, 0, "TRANSFER", friend.toString()));
        assertFalse(s.createOwned(ScreenNetworkService.network("one-too-many"), friend, null));
        assertTrue(s.access(key, trusted, 1, "TRANSFER", friend.toString()));
    }
    @Test void standaloneDisplayTransfersDoNotConsumeTheNetworkQuota() {
        var s = create();
        for (int i = 0; i < ScreenRegistryHelper.MAX_SCREEN_IDS_PER_PLAYER; i++)
            assertTrue(s.createOwned(ScreenNetworkService.network("friend-" + i), friend, null));
        String standalone = ScreenNetworkService.display(UUID.randomUUID());
        assertTrue(s.createOwned(standalone, owner, image));
        assertTrue(s.access(standalone, user, 0, "TRANSFER", friend.toString()));
        assertEquals(friend, s.snapshot(standalone).owner());
    }
    @Test void snapshotsAreImmutableAndInputsAreValidated() {
        var s=create();
        assertThrows(UnsupportedOperationException.class,()->s.snapshot(key).trusted().add(friend));
        assertFalse(s.access(key,user,0,"TRUST","invalid"));
        assertFalse(s.access(key,user,0,"VIEW","invalid"));
        assertEquals(0,s.snapshot(key).revision());
        assertThrows(IllegalArgumentException.class,()->s.ensure("network/",null,null));
        assertThrows(IllegalArgumentException.class,()->ScreenNetworkService.network("invalid space"));
    }
    @Test void trustListIsBounded() {
        var s=create();
        for (int i=0;i<64;i++) assertTrue(s.access(key,user,i,"TRUST",UUID.randomUUID().toString()));
        assertFalse(s.access(key,user,64,"TRUST",friend.toString()));
        assertEquals(64,s.snapshot(key).trusted().size());
    }
    @Test void migratesLegacyImageAndOwnerWithoutClaimingUnownedNetworks(@TempDir Path root) {
        var s=new ScreenNetworkService();
        s.init(root,Map.of("station",image,"old",image),Map.of("station",owner));
        assertEquals(image,s.snapshot(key).image()); assertEquals(owner,s.snapshot(key).owner());
        String legacy=ScreenNetworkService.network("old");
        assertFalse(s.claim(legacy,trusted)); assertTrue(s.claim(legacy,admin));
        assertTrue(s.allowed(legacy,Actor.automation(),Permission.VIEW));
    }
    @Test void emptyNetworksAndPoliciesSurviveRestartAndDoNotResurrectLegacyImages(@TempDir Path root) {
        var s=create(); s.init(root,Map.of("station",image),Map.of("station",owner));
        assertTrue(s.select(key,user,null,0)); s.access(key,user,1,"VIEW","TRUSTED");
        var restart=new ScreenNetworkService(); restart.init(root,Map.of("station",image),Map.of("station",stranger));
        assertNull(restart.snapshot(key).image()); assertEquals(owner,restart.snapshot(key).owner());
        assertEquals(Policy.TRUSTED,restart.snapshot(key).view()); assertEquals(2,restart.snapshot(key).revision());
    }
    @Test void standaloneDisplayHasSeparatePersistentOwnership(@TempDir Path root) {
        var s=new ScreenNetworkService(); s.init(root,Map.of(),Map.of());
        String display=ScreenNetworkService.display(UUID.randomUUID());
        assertTrue(s.createOwned(display,owner,image));
        assertFalse(s.allowed(display,trusted,Permission.CONTROL));
        var restart=new ScreenNetworkService(); restart.init(root,Map.of(),Map.of());
        assertEquals(owner,restart.snapshot(display).owner()); assertEquals(image,restart.snapshot(display).image());
    }
    @Test void corruptPrimaryRecoversValidatedBackupAndDoubleCorruptionFailsClosed(@TempDir Path root) throws Exception {
        var s=new ScreenNetworkService(); s.init(root,Map.of("station",image),Map.of("station",owner)); s.save();
        Files.writeString(root.resolve("screen_networks.json"),"broken");
        var recovered=new ScreenNetworkService(); recovered.init(root,Map.of(),Map.of());
        assertEquals(owner,recovered.snapshot(key).owner());
        Files.writeString(root.resolve("screen_networks.json"),"broken");
        Files.writeString(root.resolve("screen_networks.json.bak"),"broken");
        assertThrows(IllegalStateException.class,()->new ScreenNetworkService().init(root,Map.of("station",image),Map.of()));
    }
    @Test void failedPersistenceRollsBackMutation(@TempDir Path root) throws Exception {
        var s=new ScreenNetworkService(); s.init(root,Map.of("station",image),Map.of("station",owner));
        Files.createDirectory(root.resolve("screen_networks.json.tmp"));
        assertThrows(IllegalStateException.class,()->s.select(key,user,null,0));
        assertEquals(image,s.snapshot(key).image()); assertEquals(0,s.snapshot(key).revision());
    }
    @Test void switchingWorldsDoesNotLeakNetworks(@TempDir Path root) {
        var s=new ScreenNetworkService(); s.init(root.resolve("a"),Map.of("station",image),Map.of("station",owner));
        s.init(root.resolve("b"),Map.of(),Map.of()); assertNull(s.snapshot(key));
        s.init(root.resolve("a"),Map.of(),Map.of()); assertEquals(owner,s.snapshot(key).owner());
    }
    @Test void physicalMembershipAndOverridesSurviveAnchorlessReload(@TempDir Path root) {
        var s=new ScreenNetworkService(); s.init(root,Map.of("station",image),Map.of("station",owner));
        UUID display=UUID.randomUUID();
        s.updateDisplay(display,"station",true,false);
        var restart=new ScreenNetworkService(); restart.init(root,Map.of(),Map.of());
        assertEquals(new DisplayState("station",true,false),restart.displayState(display));
        restart.updateDisplay(display,"other",false,true);
        var again=new ScreenNetworkService(); again.init(root,Map.of(),Map.of());
        assertEquals("other",again.displayState(display).screenId());
        assertFalse(again.displayState(display).override()); assertTrue(again.displayState(display).aspect());
    }
    @Test void splitsInheritOwnershipAndTrustButHaveIndependentContent() {
        var s=create(); s.access(key,user,0,"TRUST",friend.toString()); s.access(key,user,1,"CONTROL","TRUSTED");
        String split=ScreenNetworkService.display(s.forkDisplay(key,image));
        assertEquals(owner,s.snapshot(split).owner()); assertTrue(s.snapshot(split).trusted().contains(friend));
        assertTrue(s.select(split,trusted,null,0));
        assertEquals(image,s.snapshot(key).image()); assertNull(s.snapshot(split).image());
        assertTrue(s.access(split,user,1,"TRANSFER",friend.toString()));
        assertEquals(owner,s.snapshot(key).owner());
    }
    @Test void legacyAnchorIdentitySurvivesRelinkAndRestart(@TempDir Path root) {
        var s=new ScreenNetworkService(); s.init(root,Map.of("station",image),Map.of("station",owner));
        UUID display=UUID.randomUUID(); String anchor="minecraft:overworld/-42,100,4096";
        s.registerAnchor(anchor,display); s.updateDisplay(display,"station",false,true);
        s.updateDisplay(display,"changed",false,true);
        var restart=new ScreenNetworkService(); restart.init(root,Map.of(),Map.of());
        assertEquals("changed",restart.displayState(restart.displayAt(anchor)).screenId());
    }
    @Test void blankAndInvalidNamesCannotBypassPersistentDisplayOwnership() {
        var helper=new ScreenRegistryHelper(org.slf4j.LoggerFactory.getLogger(getClass()));
        assertFalse(helper.canWriteScreenId("",friend,false));
        assertFalse(helper.canWriteScreenId("invalid name",friend,true));
    }
    @Test void corruptWorldSwitchCannotExposePreviousWorldPermissions(@TempDir Path root) throws Exception {
        var s=new ScreenNetworkService(); s.init(root.resolve("good"),Map.of("station",image),Map.of("station",owner));
        assertTrue(s.allowed(key,user,Permission.MANAGE));
        Path broken=root.resolve("broken"); Files.createDirectory(broken);
        Files.writeString(broken.resolve("screen_networks.json"),"broken");
        assertThrows(IllegalStateException.class,()->s.init(broken,Map.of(),Map.of()));
        assertFalse(s.allowed(key,user,Permission.MANAGE)); assertFalse(s.allowed(key,admin,Permission.MANAGE));
        assertNull(s.snapshot(key)); assertTrue(s.keys().isEmpty());
        assertFalse(s.createOwned(key,friend,null));
        assertThrows(IllegalStateException.class,()->s.ensure(key,null,friend));
    }
}
