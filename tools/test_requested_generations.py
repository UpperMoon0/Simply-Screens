import json
from pathlib import Path
import tempfile
import unittest
import legacy_screen_sources
import port_resources
import forge_1165_sources
import legacy_screen_tests
ROOT=Path(__file__).resolve().parents[1]
class RequestedGenerationsTest(unittest.TestCase):
    def test_native_116_sync_is_loader_scoped_and_retains_tag_identity(self):
        with tempfile.TemporaryDirectory() as tmp:
            fabric=Path(tmp)/'fabric';forge=Path(tmp)/'forge'
            legacy_screen_sources.generate(fabric);forge_1165_sources.generate(forge)
            name='com/nstut/simplyscreens/blocks/entities/ScreenBlockEntity.java'
            ft=(fabric/name).read_text();gt=(forge/name).read_text()
            self.assertIn('extends com.nstut.simplyscreens.compat.FabricBlockEntity',ft)
            self.assertNotIn('getUpdatePacket()',ft)
            self.assertIn('CompoundTag tag = save(new CompoundTag());',ft)
            self.assertIn('ControllerCoordinator.isBlanked(contentKey())) tag.remove("imageId");',ft)
            self.assertIn('CompoundNBT tag = save(new CompoundNBT());',gt)
            self.assertIn('ControllerCoordinator.isBlanked(contentKey())) tag.remove("imageId");',gt)
            self.assertNotIn('FabricBlockEntity',gt)
            helper=(forge/'com/nstut/simplyscreens/compat/LegacyBlockEntity.java').read_text()
            self.assertIn('onDataPacket(net.minecraft.network.NetworkManager network',helper)
            self.assertIn('packet.getType() == 0 && getBlockPos().equals(packet.getPos())',helper)
            self.assertIn('!level.isClientSide',helper)
            self.assertIn('tag.getString("id")',helper)
            self.assertNotIn('onDataPacket(', (fabric/'com/nstut/simplyscreens/compat/LegacyBlockEntity.java').read_text())

    def test_native_sync_tests_follow_target_mappings_and_remove_stale_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            output=Path(tmp);name='com/nstut/simplyscreens/compat/LegacyBlockEntitySyncTest.java'
            legacy_screen_tests.generate(output,native116=True,forge=True)
            self.assertIn('net.minecraft.network.play.server.SUpdateTileEntityPacket',(output/name).read_text())
            legacy_screen_tests.generate(output,native116=True)
            self.assertIn('net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket',(output/name).read_text())
            legacy_screen_tests.generate(output)
            self.assertFalse((output/name).exists())

    def test_legacy_generator_preserves_full_runtime(self):
        with tempfile.TemporaryDirectory() as tmp:
            output=Path(tmp);legacy_screen_sources.generate(output)
            expected={p.relative_to(ROOT/folder) for folder in ['common/src/main/java','common-1.20.1/src/main/java'] for p in (ROOT/folder).rglob('*.java')}
            actual={p.relative_to(output) for p in output.rglob('*.java')}
            self.assertTrue(expected<=actual,expected-actual)
            for name in ['api/ScreenApi.java','api/ScreenCommands.java','helpers/ScreenPacketSecurity.java','helpers/ServerImageManager.java','client/screens/ImageLoadScreen.java','network/PacketRegistries.java']:
                self.assertIn(Path('com/nstut/simplyscreens')/name,actual)
            url=(output/'com/nstut/simplyscreens/network/DownloadImageFromUrlC2SPacket.java').read_text()
            self.assertNotIn('java.net.http',url)
            self.assertIn('ScreenPacketSecurity.canModify',url)
            self.assertIn('PublicImageHttp.get(url)',url)
            self.assertIn('MAX_URL_DOWNLOAD_SIZE',url)
    def test_legacy_axis_and_attachment_hooks_are_not_silently_changed(self):
        ordinary='class A { enum Axis { HEIGHT } Axis value=Axis.HEIGHT; }'
        self.assertIn('Axis.HEIGHT',legacy_screen_sources.convert(ordinary,'A.java'))
        entity=(ROOT/'common-1.20.1/src/main/java/com/nstut/simplyscreens/blocks/entities/ScreenBlockEntity.java').read_text()
        generated=legacy_screen_sources.convert(entity,'ScreenBlockEntity.java')
        self.assertIn('setLevelAndPosition(net.minecraft.world.level.Level level, BlockPos pos)',generated)
        self.assertIn('super.setLevelAndPosition(level, pos)',generated)
        self.assertIn('ScreenLoadReconciler.enqueue',generated)
        self.assertIn('Direction.Axis.Z',generated)
    def test_forge_translates_nested_renderer_classes_and_jvm_descriptors(self):
        sample='import net.minecraft.client.renderer.RenderStateShard; class Layer extends RenderStateShard { LayeringStateShard bias; }'
        self.assertIn('LayerState bias',forge_1165_sources.convert(sample))
        descriptor='Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/vertex/PoseStack;FJZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lcom/mojang/math/Matrix4f;)V'
        transformed=forge_1165_sources.convert(descriptor)
        self.assertIn('WorldRenderer;renderLevel(Lcom/mojang/blaze3d/matrix/MatrixStack;',transformed)
        self.assertIn('Lnet/minecraft/client/renderer/ActiveRenderInfo;',transformed)
        self.assertNotIn('com/mojang/math/Matrix4f',transformed)
    def test_legacy_controller_assets_and_private_sync(self):
        for loader in ('fabric', 'forge'):
            with self.subTest(loader=loader), tempfile.TemporaryDirectory() as tmp:
                root=Path(tmp); generated=root/'sources'; assets=root/'resources'
                (legacy_screen_sources.generate if loader=='fabric' else forge_1165_sources.generate)(generated)
                port_resources.generate('1.16.5',loader,assets)
                package=generated/'com/nstut/simplyscreens'
                tile=(package/'blocks/entities/ScreenControllerBlockEntity.java').read_text()
                block=(package/'blocks/ScreenControllerBlock.java').read_text()
                self.assertIn('public ScreenControllerBlockEntity()',tile)
                self.assertIn('void tick()',tile)
                self.assertIn('getBestNeighborSignal',tile)
                self.assertIn('!player.isAlive()',tile)
                tag=tile.split('getUpdateTag() {',1)[1].split('return tag;',1)[0]
                for key in ('"id"', '"x"', '"y"', '"z"'):
                    self.assertIn(key,tag)
                for secret in ('"Owner"', '"Actor"', '"Target"', '"Value"'):
                    self.assertNotIn(secret,tag)
                self.assertNotIn('BlockEntityTicker',block)
                self.assertIn('new ScreenControllerBlockEntity()',block)
                recipe=json.loads((assets/'data/simply_screens/recipes/screen_controller.json').read_text())
                self.assertEqual('simply_screens:screen_controller',recipe['result']['item'])
                self.assertTrue((assets/'data/simply_screens/loot_tables/blocks/screen_controller.json').is_file())
                for relative in ('blockstates/screen_controller.json','models/block/screen_controller.json',
                                 'models/item/screen_controller.json','textures/block/screen_controller_front.png'):
                    self.assertTrue((assets/'assets/simply_screens'/relative).is_file(),relative)

    def test_26_2_controller_registrations_follow_native_targets(self):
        for module in ('fabric-26.2','neoforge-26.2'):
            package=ROOT/module/'src/main/java/com/nstut/simplyscreens'
            for relative in ('blocks/BlockRegistries.java','blocks/entities/BlockEntityRegistries.java','items/ItemRegistries.java'):
                source=(package/relative).read_text()
                self.assertIn('SCREEN_CONTROLLER',source)
                self.assertIn('"screen_controller"',source)
            self.assertIn('SCREEN_CONTROLLER', (package/'items/ItemRegistries.java').read_text().split('ITEM_LIST',1)[1])

    def test_native_recipes_and_language(self):
        for version,loader in [('1.16.5','fabric'),('1.16.5','forge'),('1.12.2','forge')]:
            with self.subTest(version=version,loader=loader), tempfile.TemporaryDirectory() as tmp:
                output=Path(tmp);port_resources.generate(version,loader,output)
                root='assets' if version=='1.12.2' else 'data'
                recipe=json.loads((output/f'{root}/simply_screens/recipes/screen.json').read_text())
                self.assertEqual(recipe['result']['item'],'simply_screens:screen')
                self.assertEqual(recipe['key']['A']['item'],'minecraft:quartz')
                self.assertNotIn('category',recipe)
                if version=='1.16.5':
                    self.assertEqual(6,json.loads((output/'pack.mcmeta').read_text())['pack']['pack_format'])
                lang='en_us.lang' if version=='1.12.2' else 'en_us.json'
                self.assertTrue((output/'assets/simply_screens/lang'/lang).is_file())
    def test_26_rendering_uses_backend_neutral_api(self):
        root=ROOT/'common-26.2/src/main/java/com/nstut/simplyscreens/client/renderers'
        source='\n'.join(p.read_text() for p in root.glob('*.java'))
        self.assertNotIn('org.lwjgl.opengl',source)
        self.assertIn('withBindGroupLayout',source)
        self.assertIn('transientMemory().uploadGpu',source)
        self.assertIn('encoder.submit()',source)
        self.assertNotIn('CompareOp.LESS_THAN_OR_EQUAL',source)
        self.assertIn('CompareOp.GREATER_THAN_OR_EQUAL',source)
    def test_legacy_direction_is_checked_before_packet_decode(self):
        source=(ROOT/'common-1.20.1/src/main/java/com/nstut/simplyscreens/network/PacketRegistries.java').read_text()
        generated=legacy_screen_sources.convert(source,'PacketRegistries.java')
        import re
        source_receivers = re.findall(r'NetworkManager\.registerReceiver\(NetworkManager\.(c2s|s2c)\(\), (.*?), \(buf, ctx\)', source)
        generated_receivers = re.findall(r'DirectionalReceivers\.register\(NetworkManager\.(c2s|s2c)\(\), (.*?), \(buf, ctx\)', generated)
        self.assertEqual(source_receivers, generated_receivers)
        self.assertEqual(22, len(set(generated_receivers)))
        self.assertIn(('c2s', 'CONTROLLER_C2S'), generated_receivers)
        self.assertIn(('s2c', 'CONTROLLER_S2C'), generated_receivers)
        guard=(ROOT/'common-1.16.5/src/main/java/com/nstut/simplyscreens/compat/DirectionalReceivers.java').read_text()
        self.assertIn('context.getEnvironment() == expected',guard)
        self.assertLess(guard.index('context.getEnvironment() == expected'),guard.index('receiver.receive(buffer, context)'))
    def test_legacy_optional_guide_uses_native_serializer(self):
        for loader in ('fabric','forge'):
            with tempfile.TemporaryDirectory() as tmp:
                output=Path(tmp);port_resources.generate('1.16.5',loader,output)
                recipe=json.loads((output/'data/simply_screens/recipes/guide_book.json').read_text())
                self.assertEqual('simply_screens:guide_book',recipe['type'])
                book=json.loads((output/'data/simply_screens/patchouli_books/guide/book.json').read_text())
                self.assertEqual('simply_screens:item/guide_book',book['model'])
                self.assertNotIn('amethyst shard',(output/'assets/simply_screens/patchouli_books/guide/en_us/entries/guide.json').read_text())
    def test_forge_local_native_jars_use_actual_dependency_remapping(self):
        source=(ROOT/'forge-1.16.5/build.gradle').read_text()
        self.assertNotIn('fg.deobf(files(',source)
        self.assertIn('flatDir',source)
        self.assertIn('includeModule',source)
        self.assertIn('fg.deobf("com.nstut.portdeps:',source)
    def test_gradle_inputs_use_supported_directory_api(self):
        self.assertNotIn('inputs.dirs', (ROOT/'gradle/legacy-port.gradle').read_text())
    def test_neoforge_runtime_configuration_is_explicit(self):
        source=(ROOT/'neoforge-26.2/build.gradle').read_text()
        self.assertNotIn('localRuntime ',source)
        self.assertIn('runtimeOnly files(portPacketweaveJar)',source)
    def test_native_source_archives_and_jabel_jvm_arguments(self):
        modern=(ROOT/'gradle/requested-port.gradle').read_text()
        self.assertRegex(modern,r'sourcesJar \{[^}]*duplicatesStrategy=DuplicatesStrategy.EXCLUDE')
        legacy=(ROOT/'gradle/legacy-port.gradle').read_text()
        self.assertEqual(2,legacy.count('singleFile}".toString()'))
    def test_fabric_legacy_declared_refmap_is_actually_generated(self):
        self.assertIn('useLegacyMixinAp = true',(ROOT/'fabric-1.16.5/build.gradle').read_text())
    def test_forge_runs_inherit_after_native_userdev_configuration(self):
        for target in ('forge-1.12.2','forge-1.16.5'):
            build=(ROOT/target/'build.gradle').read_text()
            self.assertIn('child minecraft.runs.server',build)
            self.assertIn('child minecraft.runs.client',build)
            self.assertNotIn('parent minecraft.runs.server',build)
    def test_legacy_texture_cleanup_uses_owned_removal_and_single_error_registration(self):
        import forge_1122_sources
        source=(ROOT/'common-1.20.1/src/main/java/com/nstut/simplyscreens/helpers/ClientImageManager.java').read_text()
        for convert in (legacy_screen_sources.convert,forge_1122_sources.convert):
            generated=convert(source,'ClientImageManager.java')
            self.assertIn('texture == errorTexture && texture != null',generated)
            self.assertIn('return errorTextureLocation;',generated)
            self.assertIn('errorTexture = null;',generated)
            self.assertIn('LegacyTextureLifecycle.release(',generated)
            self.assertNotIn('getTextureManager().release(',generated)
            self.assertNotIn('getTextureManager().deleteTexture(',generated)
            self.assertNotIn('getDynamicTextureLocation(',generated)
        for loader in ('fabric','forge'):
            config=json.loads((ROOT/(loader+'-1.16.5/src/main/resources/simplyscreens-color.mixins.json')).read_text())
            self.assertIn('TextureManagerAccessor',config['client'])
    def test_forge_112_uses_official_noninjecting_merge_and_separate_cache(self):
        source=(ROOT/'gradle/forge-1122-merge.gradle').read_text()
        self.assertIn("net.minecraft:joined:1.12.2-20200226.224830",source)
        self.assertIn("artifact.group != 'net.minecraft'",source)
        self.assertIn("artifact.name != 'joined'",source)
        self.assertIn("artifact.version != '1.12.2'",source)
        self.assertIn("repositories.addFirst(repository)",source)
        self.assertIn("minecraft.accessTransformer",source)
        self.assertIn("implements ArtifactProvider<ArtifactIdentifier>",source)
        self.assertNotIn("extends BaseRepo",source)
        self.assertIn("tasks.named('check').configure",source)
        self.assertNotIn("tasks.matching",source)
        self.assertIn("merged == null || !merged.isFile()",source)
        marker=(ROOT/'gradle/forge-1122-merge-cache.cfg').read_text()
        self.assertTrue(all(not line.strip() or line.lstrip().startswith('#') for line in marker.splitlines()))
        self.assertIn("apply from:'../gradle/forge-1122-merge.gradle'",(ROOT/'forge-1.12.2/build.gradle').read_text())
    def test_block_orientable_parents_have_all_native_texture_slots(self):
        for directory in ('common/src/main/resources','neoforge-26.1.2/src/main/resources'):
            for path in (ROOT/directory/'assets/simply_screens/models/block').glob('*.json'):
                model=json.loads(path.read_text())
                if model.get('parent') == 'minecraft:block/orientable':
                    self.assertTrue({'front','side','top','bottom'} <= model['textures'].keys(),path)
    def test_fabric_116_uses_the_native_aggregate_api_mod_id(self):
        metadata=json.loads((ROOT/'fabric-1.16.5/src/main/resources/fabric.mod.json').read_text())
        self.assertIn('fabric',metadata['depends'])
        self.assertNotIn('fabric-api',metadata['depends'])
    def test_native_dependency_pins_match_machine_lock_and_documentation(self):
        import re
        lock=json.loads((ROOT/'tools/requested-dependencies.lock.json').read_text())
        self.assertEqual(1,lock['schema'])
        self.assertEqual({'packetweave','openui'},set(lock['dependencies']))
        docs=(ROOT/'docs/requested-generations.md').read_text()
        self.assertIn('tools/requested-dependencies.lock.json',docs)
        for dependency in lock['dependencies'].values():
            self.assertRegex(dependency['commit'],r'^[a-f0-9]{40}$')
            self.assertNotIn(dependency['commit'],docs,
                             'Evergreen guidance must not duplicate source pins')
    def test_fabric_116_external_display_keeps_java8_native_classpath(self):
        build=(ROOT/'fabric-1.16.5/build.gradle').read_text()
        self.assertIn('JavaLanguageVersion.of(8)',build)
        self.assertIn('tasks.withType(net.fabricmc.loom.task.AbstractRunTask).configureEach { useXvfb.set(false) }',build)
        runner=(ROOT/'tools/requested_live_join.py').read_text()
        self.assertIn("prefix=[xvfb,'-a']",runner)
        self.assertIn('return prefix+cmd',runner)
    def test_legacy_prejoin_diagnostics_do_not_dismiss_native_error_screens(self):
        source=(ROOT/'common-1.16.5/src/main/java/com/nstut/simplyscreens/client/testing/NativeClientAcceptance.java').read_text()
        self.assertIn('if (!LiveJoinTestProtocol.isEnabled() && !integrated) return;',source)
        self.assertIn('Native join probe waiting: {}',source)
        self.assertIn('client.screen.getClass().getName()',source)
        self.assertIn('client.allowsMultiplayer()',source)
        self.assertNotIn('setScreen(',source)
        self.assertNotIn('ConnectScreen',source)
    def test_fabric_116_join_waits_for_initial_reload_and_native_account_eligibility(self):
        root=ROOT/'common-1.16.5/src/main/java/com/nstut/simplyscreens/client/testing'
        acceptance=(root/'NativeClientAcceptance.java').read_text()
        driver=(root/'NativeMultiplayerJoin.java').read_text()
        self.assertIn('else NativeMultiplayerJoin.tick(client);',acceptance)
        self.assertIn('!LiveJoinTestProtocol.isEnabled()',driver)
        self.assertIn('Boolean.getBoolean("simplyscreens.integratedAcceptance")',driver)
        self.assertIn('client.screen instanceof TitleScreen, client.getOverlay() != null, client.allowsMultiplayer()',driver)
        self.assertLess(driver.index('if (!GATE.claim('),driver.index('new ConnectScreen('))
        self.assertIn('new ConnectScreen(client.screen, client, "127.0.0.1", 25575)',driver)
        import forge_1165_sources
        native=forge_1165_sources.convert(driver)
        self.assertIn('import net.minecraft.client.gui.screen.ConnectingScreen;',native)
        self.assertIn('new ConnectingScreen(client.screen, client, "127.0.0.1", 25575)',native)
        self.assertNotIn('net.minecraft.client.gui.screens.ConnectScreen',native)
        import forge_1122_sources
        with tempfile.TemporaryDirectory() as directory:
            output=Path(directory)
            forge_1122_sources.generate(output)
            self.assertFalse(list(output.rglob('NativeMultiplayerJoin.java')))
            for path in output.rglob('*.java'):
                self.assertNotIn('NativeMultiplayerJoin.tick',path.read_text())
        build=(ROOT/'fabric-1.16.5/build.gradle').read_text()
        live=build[build.index('liveJoinTestClient {'):build.index('liveJoinTestServer {')]
        self.assertIn("property 'simplyscreens.connectAfterInitialReload','true'",live)
        self.assertNotIn("'--server'",live)
        self.assertNotIn("'--port'",live)
    def test_only_isolated_native_server_tasks_forward_harness_input(self):
        for target in ('forge-1.12.2','fabric-1.16.5','forge-1.16.5','fabric-26.2','neoforge-26.2'):
            source=(ROOT/target/'build.gradle').read_text()
            self.assertEqual(1,source.count('standardInput=System.in'))
            self.assertIn("if(name == 'runLiveJoinTestServer') standardInput=System.in",source)
            self.assertIn('tasks.withType(JavaExec).configureEach',source)
    def test_shutdown_watchdog_is_failure_not_a_success_exit(self):
        source=(ROOT/'common/src/main/java/com/nstut/simplyscreens/testing/LiveJoinTestProtocol.java').read_text()
        self.assertIn('System.exit(1)',source);self.assertNotIn('System.exit(0)',source)
        self.assertIn('SIMPLYSCREENS_LIVE_JOIN_TEST_FAIL clean shutdown watchdog expired',source)
    def test_no_unofficial_112_fabric_target(self):
        self.assertFalse((ROOT/'fabric-1.12.2').exists())
if __name__=='__main__':unittest.main()
