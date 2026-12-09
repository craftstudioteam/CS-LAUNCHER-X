package pro.cslauncher.app.ui

import org.junit.Assert.*
import org.junit.Test
import pro.cslauncher.app.ui.screens.skinFaces3D
import pro.cslauncher.app.ui.screens.PlayerEmote
import pro.cslauncher.app.ui.screens.playerPose
import kotlin.math.PI

class Skin3dGeometryTest {
    @Test fun atlasCoordinatesAndProjectionStayValidForBothSkinFormats() {
        for (modern in listOf(false, true)) for (slim in listOf(false, true))
            for (angle in listOf(-3.0f, -1.0f, -0.36f, 0f, 1.0f, 3.0f)) {
                val faces = skinFaces3D(angle, 0.14f, PI.toFloat() / 2, slim, modern)
                assertTrue("model must contain visible faces", faces.size >= 6)
                for (face in faces) {
                    assertEquals(4, face.corners.size)
                    assertTrue(face.corners.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
                    assertTrue(face.uv.x >= 0 && face.uv.y >= 0)
                    assertTrue(face.uv.x + face.uv.width <= 64)
                    assertTrue(face.uv.y + face.uv.height <= if (modern) 64 else 32)
                }
                assertTrue("far faces must be painted before near faces", faces.zipWithNext().all { (a, b) -> a.depth >= b.depth })
            }
    }

    @Test fun visibleFacesUseBoundedDirectionalLighting() {
        val faces = skinFaces3D(-.36f, .14f, 0f, false, true)
        assertTrue(faces.all { it.light in .68f..1f })
        assertTrue(faces.map { it.light }.distinct().size > 1)
    }

    @Test fun playerRotationAndIdleAnimationChangeTheProjectedMesh() {
        val a = skinFaces3D(-0.36f, 0.14f, 0f, false, true)
        val rotated = skinFaces3D(0.6f, 0.14f, 0f, false, true)
        val animated = skinFaces3D(-0.36f, 0.14f, (PI / 2).toFloat(), false, true)
        assertNotEquals(a, rotated)
        assertNotEquals(a, animated)
    }
    @Test fun emotesProduceDistinctAnimatedPoses() {
        val poses = PlayerEmote.entries.map { playerPose(it, .7f) }
        assertEquals(PlayerEmote.entries.size, poses.distinct().size)
        for (emote in PlayerEmote.entries) {
            assertNotEquals("$emote should animate", playerPose(emote, 0f), playerPose(emote, .7f))
            val faces = skinFaces3D(-.36f, .14f, .7f, true, true, emote)
            assertTrue(faces.isNotEmpty())
            assertTrue(faces.flatMap { it.corners }.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
        }
    }

    @Test fun capeRemainsDepthSorted() {
        val faces = skinFaces3D(2.8f, .14f, .7f, false, true, PlayerEmote.DANCE, cape = true)
        assertTrue(faces.any { it.material == 1 })
        assertTrue(faces.zipWithNext().all { (a, b) -> a.depth >= b.depth })
        // Looking directly at the player's back (yaw = PI), the cape's outer +Z artwork (1,1,10,16) must face the camera
        val backFaces = skinFaces3D(PI.toFloat(), 0f, 0f, false, true, PlayerEmote.IDLE, cape = true)
        assertTrue(backFaces.any { it.material == 1 && it.uv == pro.cslauncher.app.ui.screens.SkinUv(1, 1, 10, 16) })
    }
    @Test fun sixSevenHasTwoDistinctHandAnchorsThatMoveWithThePose() {
        for (slim in listOf(false, true)) {
            val a = skinFaces3D(0f, .14f, .6f, slim, true, PlayerEmote.SIX_SEVEN)
            val b = skinFaces3D(0f, .14f, -.6f, slim, true, PlayerEmote.SIX_SEVEN)
            val six = a.single { it.material == 2 }.corners.first()
            val seven = a.single { it.material == 3 }.corners.first()
            assertNotEquals(six, seven)
            assertNotEquals(six, b.single { it.material == 2 }.corners.first())
            assertNotEquals(seven, b.single { it.material == 3 }.corners.first())
            assertTrue(skinFaces3D(0f, .14f, .6f, slim, true, PlayerEmote.DANCE).none { it.material >= 2 })
        }
    }
    @Test fun sixSevenBendsAndAlternatesBothElbows() {
        val a = playerPose(PlayerEmote.SIX_SEVEN, .6f)
        val b = playerPose(PlayerEmote.SIX_SEVEN, -.6f)
        assertTrue(a.leftElbow < 0 && a.rightElbow < 0)
        assertTrue(a.leftElbow > b.leftElbow)
        assertTrue(a.rightElbow < b.rightElbow)
        assertNotEquals(skinFaces3D(0f, .14f, .6f, false, true, PlayerEmote.SIX_SEVEN), skinFaces3D(0f, .14f, -.6f, false, true, PlayerEmote.SIX_SEVEN))
    }

    @Test fun waveAndHelloUseSideToSideForearmWaveMotion() {
        for (e in listOf(PlayerEmote.WAVE, PlayerEmote.WAVE_BOTH)) {
            val a = playerPose(e, .4f)
            val b = playerPose(e, -.4f)
            assertNotEquals("$e must wave forearm side-to-side", a.leftForearmRoll, b.leftForearmRoll)
        }
        val helloA = playerPose(PlayerEmote.WAVE_BOTH, .4f)
        val helloB = playerPose(PlayerEmote.WAVE_BOTH, -.4f)
        assertNotEquals(helloA.rightForearmRoll, helloB.rightForearmRoll)
    }

    @Test fun rocketHypeRaisesArmsAndBillowsCape() {
        val pose = playerPose(PlayerEmote.ROCKET_HYPE, 1.1f)
        assertTrue(pose.leftRoll > 1.8f && pose.rightRoll < -1.8f)
        assertTrue((pose.capeLift ?: 0f) > 0.25f)
        val crouch = playerPose(PlayerEmote.ROCKET_HYPE, 0.35f)
        val hover = playerPose(PlayerEmote.ROCKET_HYPE, 4.2f)
        assertNotEquals(crouch, hover)
    }
}
