package com.nstut.simplyscreens.helpers;

import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import dev.ryanhcode.sable.companion.math.Pose3d;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScreenAudioReachTest {
    @Test void movingScreenUsesLogicalPoseAndUnresolvedPlotsFailClosed() {
        var sable = mock(SableCompanion.class);
        var pos = new BlockPos(45000, 13, -15000);
        var center = Vec3.atCenterOf(pos);
        assertEquals(center, ScreenPacketSecurity.logicalPosition(sable, null, pos));
        when(sable.isInPlotGrid(null, pos)).thenReturn(true);
        assertNull(ScreenPacketSecurity.logicalPosition(sable, null, pos));
        var body = mock(SubLevelAccess.class);
        when(sable.getContaining(null, pos)).thenReturn(body);
        var pose = new Pose3d();
        when(body.logicalPose()).thenReturn(pose);
        pose.rotationPoint().set(center.x, center.y, center.z);
        pose.position().set(3, 4, 5);
        assertEquals(new Vec3(3, 4, 5), ScreenPacketSecurity.logicalPosition(sable, null, pos));
        pose.position().add(20, 0, 0);
        assertEquals(new Vec3(23, 4, 5), ScreenPacketSecurity.logicalPosition(sable, null, pos));
    }
}
