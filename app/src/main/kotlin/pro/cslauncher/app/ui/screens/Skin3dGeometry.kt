package pro.cslauncher.app.ui.screens

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A small orthographic 3D mesh for the 64x64 Minecraft skin atlas. No Android or GL dependencies. */
internal data class SkinPoint(val x: Float, val y: Float, val z: Float)
internal data class SkinUv(val x: Int, val y: Int, val width: Int, val height: Int)

internal enum class PlayerEmote(val label: String, val symbol: String) {
    IDLE("Idle", "•"),
    SIX_SEVEN("6-7", "67"),
    WAVE("Wave", "✋"),
    DANCE("Dance", "♫"),
    WALK("Walk", "◉"),
    JUMP("Jump", "↑"),
    CHEER("Cheer", "★"),
    BOW("Bow", "↓"),
    NOD("Nod", "✓"),
    SHAKE("No", "×"),
    GROOVE("Groove", "♪"),
    SPIN("Spin", "↻"),
    PUNCH("Punch", "◆"),
    SALUTE("Salute", "✦"),
    STRETCH("Stretch", "↟"),
    SWAY("Sway", "≈"),
    JUMPING_JACK("Star jump", "✳"),
    CLAP("Clap", "✦"),
    DAB("Dab", "⚡"),
    POINT("Point", "➜"),
    WAVE_BOTH("Hello", "✋"),
    SHUFFLE("Shuffle", "♬"),
    BOXING("Boxing", "◆"),
    SHRUG("Shrug", "?"),
    FLOAT("Float", "☁"),
    VICTORY("Victory", "✌"),
    SIDE_STEP("Side step", "↔"),
    LOOK_AROUND("Look", "◉"),
    BOUNCE("Bounce", "↑"),
    ROCKET_HYPE("Rocket Hype", "★"),
    DOWNLOADING("Downloading", "↓")
}

internal data class SkinPose(
    val leftArm: Float = 0f,
    val rightArm: Float = 0f,
    val leftLeg: Float = 0f,
    val rightLeg: Float = 0f,
    val leftRoll: Float = 0f,
    val rightRoll: Float = 0f,
    val bounce: Float = 0f,
    val twist: Float = 0f,
    val tilt: Float = 0f,
    val leftElbow: Float = 0f,
    val rightElbow: Float = 0f,
    val leftKnee: Float = 0f,
    val rightKnee: Float = 0f,
    val leftLegRoll: Float = 0f,
    val rightLegRoll: Float = 0f,
    val headPitch: Float = 0f,
    val headYaw: Float = 0f,
    val headRoll: Float = 0f,
    val bodyLean: Float = 0f,
    val bodyRoll: Float = 0f,
    val leftForearmRoll: Float = 0f,
    val rightForearmRoll: Float = 0f,
    val leftShoulderLift: Float = 0f,
    val rightShoulderLift: Float = 0f,
    val hipShiftX: Float = 0f,
    val capeLift: Float? = null,
)

/** Smoothly eased wave (-1..1) with natural dwell at motion peaks for organic, non-robotic limb motion. */
private fun easeWave(phase: Float): Float {
    val s = sin(phase)
    return s * (1.28f - 0.28f * s * s)
}

/** Sharp-snap beat curve (-1..1) for crisp dance / hype hits. */
private fun beatWave(phase: Float): Float {
    val s = sin(phase)
    return s * (1.42f - 0.42f * s * s)
}

internal fun playerPose(emote: PlayerEmote, phase: Float): SkinPose {
    val s = sin(phase)
    val c = cos(phase)
    val e = easeWave(phase)
    val s2 = sin(phase * 2f)
    val c2 = cos(phase * 2f)
    val e2 = easeWave(phase * 2f)
    val b = beatWave(phase)
    val b2 = beatWave(phase * 2f)
    return when (emote) {
        PlayerEmote.IDLE -> SkinPose(
            leftArm = e * .08f,
            rightArm = -e * .08f,
            leftRoll = .06f + abs(s) * .035f,
            rightRoll = -.06f - abs(s) * .035f,
            leftElbow = -.14f + e * .05f,
            rightElbow = -.14f - e * .05f,
            leftKnee = .07f + abs(s) * .05f,
            rightKnee = .07f + abs(c) * .05f,
            bounce = -abs(s) * .20f,
            headYaw = e * .16f,
            headPitch = c * .05f,
            headRoll = e * .05f,
            hipShiftX = e * .22f,
            tilt = c * .025f,
        )

        // Signature 6-7 juggle scale emote: expressive alternating palms, shoulder groove, hip sway & confident nod
        PlayerEmote.SIX_SEVEN -> SkinPose(
            leftArm = -.86f + e * .34f,
            rightArm = -.86f - e * .34f,
            leftRoll = .22f + e * .22f,
            rightRoll = -.22f + e * .22f,
            leftElbow = -1.16f + e * .34f,
            rightElbow = -1.16f - e * .34f,
            leftForearmRoll = -.20f + c * .08f,
            rightForearmRoll = .20f + c * .08f,
            leftShoulderLift = -e * .60f - .18f,
            rightShoulderLift = e * .60f - .18f,
            leftLeg = -.14f - e * .12f,
            rightLeg = -.14f + e * .12f,
            leftKnee = .30f + e * .18f,
            rightKnee = .30f - e * .18f,
            leftLegRoll = -.09f,
            rightLegRoll = .09f,
            bounce = -abs(s2) * .85f - .25f,
            twist = e * .22f,
            headYaw = e * .22f,
            headPitch = -.06f + abs(s2) * .13f,
            headRoll = e * .16f,
            bodyRoll = -e * .10f,
            bodyLean = .04f,
            hipShiftX = e * .65f,
            tilt = c * .04f,
            capeLift = .14f + abs(e) * .08f,
        )

        // Warm, lifelike Wave: raised arm with true side-to-side forearm/wrist wave, relaxed hip shift & friendly tilt
        PlayerEmote.WAVE -> SkinPose(
            leftRoll = 2.48f + s * .08f,
            leftArm = -.34f + c * .05f,
            leftElbow = -.24f + c2 * .12f,
            leftForearmRoll = e2 * .48f,
            leftShoulderLift = -.58f,
            rightRoll = -.34f,
            rightArm = .12f,
            rightElbow = -.52f,
            rightForearmRoll = .26f,
            leftLeg = -.08f,
            rightLeg = .14f,
            leftKnee = .16f + abs(s) * .06f,
            rightKnee = .08f,
            leftLegRoll = -.05f,
            rightLegRoll = .07f,
            bounce = -abs(s) * .48f,
            twist = -.20f + e * .06f,
            headYaw = .24f + e * .07f,
            headPitch = -.08f + abs(s) * .06f,
            headRoll = -.18f + e * .06f,
            bodyRoll = -.07f,
            hipShiftX = .55f,
            capeLift = .11f,
        )

        // Joyful "Hello!" double-arm greeting: crisp alternating side-to-side forearm waves, happy step-hop & bright head bob
        PlayerEmote.WAVE_BOTH -> SkinPose(
            leftRoll = 2.42f + s * .10f,
            rightRoll = -2.42f - s * .10f,
            leftArm = -.36f,
            rightArm = -.36f,
            leftElbow = -.26f + c2 * .10f,
            rightElbow = -.26f - c2 * .10f,
            leftForearmRoll = e2 * .48f,
            rightForearmRoll = -e2 * .48f,
            leftShoulderLift = -.52f,
            rightShoulderLift = -.52f,
            leftLeg = e * .24f,
            rightLeg = -e * .24f,
            leftKnee = .22f + maxOf(0f, e) * .28f,
            rightKnee = .22f + maxOf(0f, -e) * .28f,
            leftLegRoll = -.08f,
            rightLegRoll = .08f,
            bounce = -abs(s2) * 1.05f,
            twist = e * .16f,
            headPitch = -.12f + abs(s2) * .10f,
            headYaw = e * .16f,
            headRoll = c * .12f,
            bodyRoll = e * .07f,
            bodyLean = -.05f,
            hipShiftX = e * .45f,
            capeLift = .18f + abs(s) * .08f,
        )

        PlayerEmote.DANCE -> SkinPose(
            leftRoll = 1.32f + b * .62f,
            rightRoll = -1.32f + b * .62f,
            leftArm = -.30f + c * .28f,
            rightArm = -.30f - c * .28f,
            leftElbow = -.58f + s2 * .32f,
            rightElbow = -.58f - s2 * .32f,
            leftForearmRoll = -e * .24f,
            rightForearmRoll = e * .24f,
            leftShoulderLift = -maxOf(0f, b) * .35f,
            rightShoulderLift = -maxOf(0f, -b) * .35f,
            leftLeg = e * .55f,
            rightLeg = -e * .55f,
            leftKnee = .34f + maxOf(0f, -e) * .48f,
            rightKnee = .34f + maxOf(0f, e) * .48f,
            bounce = -abs(s2) * 1.45f,
            twist = b * .42f,
            headYaw = -e * .22f,
            headRoll = c * .18f,
            bodyRoll = e * .12f,
            hipShiftX = e * .75f,
            tilt = c * .08f,
            capeLift = .20f + abs(s2) * .10f,
        )

        PlayerEmote.WALK -> SkinPose(
            leftArm = e * .72f,
            rightArm = -e * .72f,
            leftElbow = -.18f - maxOf(0f, -e) * .30f,
            rightElbow = -.18f - maxOf(0f, e) * .30f,
            leftLeg = -e * .74f,
            rightLeg = e * .74f,
            leftKnee = .08f + maxOf(0f, e) * .58f,
            rightKnee = .08f + maxOf(0f, -e) * .58f,
            bounce = -abs(s2) * .55f,
            twist = e * .10f,
            bodyLean = .09f,
            headPitch = -.04f,
            hipShiftX = e * .25f,
            capeLift = .16f + abs(e) * .06f,
        )

        PlayerEmote.JUMP -> SkinPose(
            leftRoll = .70f + abs(e) * .85f,
            rightRoll = -.70f - abs(e) * .85f,
            leftArm = -.40f * abs(e),
            rightArm = -.40f * abs(e),
            leftElbow = -.38f * abs(e),
            rightElbow = -.38f * abs(e),
            leftShoulderLift = -abs(e) * .45f,
            rightShoulderLift = -abs(e) * .45f,
            leftLeg = -.30f * abs(e),
            rightLeg = .24f * abs(e),
            leftKnee = .68f * abs(e),
            rightKnee = .52f * abs(e),
            bounce = -abs(s) * 3.9f,
            headPitch = -.14f * abs(e),
            capeLift = .28f * abs(e) + .06f,
        )

        PlayerEmote.CHEER -> SkinPose(
            leftRoll = 2.55f + e * .18f,
            rightRoll = -2.55f - e * .18f,
            leftArm = -.24f,
            rightArm = -.24f,
            leftElbow = -.28f + s2 * .14f,
            rightElbow = -.28f - s2 * .14f,
            leftForearmRoll = e2 * .22f,
            rightForearmRoll = -e2 * .22f,
            leftShoulderLift = -.48f,
            rightShoulderLift = -.48f,
            leftLeg = -.14f,
            rightLeg = .14f,
            leftKnee = .22f + abs(c) * .24f,
            rightKnee = .22f + abs(c) * .24f,
            bounce = -abs(s) * 1.75f,
            headPitch = -.16f,
            headRoll = e * .12f,
            capeLift = .22f + abs(s) * .10f,
        )

        PlayerEmote.BOW -> SkinPose(
            leftArm = -.44f + e * .10f,
            rightArm = -.44f + e * .10f,
            leftElbow = -.38f,
            rightElbow = -.38f,
            leftForearmRoll = -.16f,
            rightForearmRoll = .16f,
            leftKnee = .14f,
            rightKnee = .14f,
            bodyLean = .30f + (e + 1f) * .18f,
            headPitch = .22f + (e + 1f) * .10f,
            tilt = .14f + (e + 1f) * .08f,
        )

        PlayerEmote.NOD -> SkinPose(
            headPitch = e * .28f,
            headYaw = c * .05f,
            leftArm = e * .06f,
            rightElbow = -.14f,
            tilt = e * .06f,
        )

        PlayerEmote.SHAKE -> SkinPose(
            headYaw = e * .44f,
            headRoll = -e * .09f,
            rightArm = e * .06f,
            leftRoll = .08f,
            twist = e * .12f,
        )

        PlayerEmote.GROOVE -> SkinPose(
            leftArm = e * .48f,
            rightArm = -e * .48f,
            leftRoll = .78f + b * .52f,
            rightRoll = -.78f + b * .52f,
            leftElbow = -.66f + c * .26f,
            rightElbow = -.66f - c * .26f,
            leftForearmRoll = -c * .18f,
            rightForearmRoll = c * .18f,
            leftKnee = .28f + e * .22f,
            rightKnee = .28f - e * .22f,
            bounce = -abs(s2) * .95f,
            twist = c * .30f,
            headRoll = e * .16f,
            bodyRoll = -c * .10f,
            hipShiftX = c * .68f,
        )

        PlayerEmote.SPIN -> SkinPose(
            leftRoll = 1.15f,
            rightRoll = -1.15f,
            leftElbow = -.34f,
            rightElbow = -.34f,
            leftLegRoll = -.14f,
            rightLegRoll = .14f,
            twist = phase,
            bounce = -abs(s) * .95f,
            headYaw = .15f,
            capeLift = .32f,
        )

        PlayerEmote.PUNCH -> SkinPose(
            leftArm = -.55f - (b + 1f) * .74f,
            rightArm = -.55f - (1f - b) * .74f,
            leftElbow = -.35f + maxOf(0f, -b) * .28f,
            rightElbow = -.35f + maxOf(0f, b) * .28f,
            leftLeg = -.24f,
            rightLeg = .30f,
            leftKnee = .24f,
            rightKnee = .28f,
            twist = b * .36f,
            bodyLean = .15f,
            headYaw = -b * .18f,
            bounce = -abs(s) * .45f,
        )

        PlayerEmote.SALUTE -> SkinPose(
            leftRoll = 1.68f,
            leftArm = -.86f,
            leftElbow = -1.48f + e * .10f,
            leftForearmRoll = .24f,
            leftShoulderLift = -.24f,
            rightArm = e * .05f,
            rightRoll = -.08f,
            twist = -.14f,
            headPitch = -.06f,
            headYaw = .10f,
        )

        PlayerEmote.STRETCH -> SkinPose(
            leftRoll = 2.76f + e * .12f,
            rightRoll = -2.76f - e * .12f,
            leftElbow = -.16f + e * .08f,
            rightElbow = -.16f + e * .08f,
            leftShoulderLift = -.55f * abs(e),
            rightShoulderLift = -.55f * abs(e),
            leftLegRoll = -.06f,
            rightLegRoll = .06f,
            bounce = -abs(s) * .45f,
            headPitch = -.22f * abs(e),
            bodyLean = -.08f * abs(e),
        )

        PlayerEmote.SWAY -> SkinPose(
            leftRoll = .38f + e * .26f,
            rightRoll = -.38f + e * .26f,
            leftElbow = -.24f,
            rightElbow = -.24f,
            leftLegRoll = -.10f,
            rightLegRoll = .10f,
            twist = e * .22f,
            bodyRoll = c * .12f,
            headRoll = -c * .11f,
            hipShiftX = c * .60f,
            tilt = c * .08f,
        )

        PlayerEmote.JUMPING_JACK -> SkinPose(
            leftRoll = .25f + (e + 1f) * 1.26f,
            rightRoll = -.25f - (e + 1f) * 1.26f,
            leftLegRoll = -(e + 1f) * .28f,
            rightLegRoll = (e + 1f) * .28f,
            leftKnee = .22f * abs(s),
            rightKnee = .22f * abs(s),
            bounce = -abs(s) * 2.4f,
            capeLift = .24f * abs(s) + .06f,
        )

        PlayerEmote.CLAP -> SkinPose(
            leftArm = -1.25f,
            rightArm = -1.25f,
            leftRoll = .36f + b * .28f,
            rightRoll = -.36f - b * .28f,
            leftElbow = -1.12f + b * .30f,
            rightElbow = -1.12f - b * .30f,
            leftForearmRoll = -.18f,
            rightForearmRoll = .18f,
            leftKnee = .16f * abs(s),
            rightKnee = .16f * abs(s),
            bounce = -abs(s) * .38f,
            headPitch = .06f + abs(s) * .06f,
        )

        PlayerEmote.DAB -> SkinPose(
            leftArm = -1.25f,
            leftRoll = 1.78f,
            leftElbow = -.86f + e * .12f,
            leftForearmRoll = .32f,
            rightRoll = -2.38f - c * .08f,
            rightArm = -.24f,
            rightForearmRoll = -.14f,
            leftKnee = .28f,
            rightLeg = .24f,
            twist = -.32f,
            bodyLean = .16f,
            headPitch = .48f,
            headYaw = .44f,
            hipShiftX = .40f,
            tilt = .10f + e * .05f,
        )

        PlayerEmote.POINT -> SkinPose(
            leftArm = -1.50f + e * .10f,
            leftRoll = .18f,
            rightArm = e * .08f,
            rightRoll = -.18f,
            leftKnee = .16f,
            twist = .16f + e * .08f,
            headYaw = -.14f,
            bodyLean = .08f,
        )

        PlayerEmote.SHUFFLE -> SkinPose(
            leftArm = e * .50f,
            rightArm = -e * .50f,
            leftElbow = -.46f + c * .22f,
            rightElbow = -.46f - c * .22f,
            leftLeg = e * .98f,
            rightLeg = -e * .98f,
            leftKnee = .45f + maxOf(0f, -e) * .48f,
            rightKnee = .45f + maxOf(0f, e) * .48f,
            bounce = -abs(s2) * 1.15f,
            twist = c * .30f,
            bodyRoll = e * .10f,
            hipShiftX = c * .65f,
            capeLift = .20f,
        )

        PlayerEmote.BOXING -> SkinPose(
            leftArm = -1.16f - b * .58f,
            rightArm = -1.16f + b * .58f,
            leftElbow = -.72f + b * .40f,
            rightElbow = -.72f - b * .40f,
            leftForearmRoll = -.18f,
            rightForearmRoll = .18f,
            leftLeg = -.28f,
            rightLeg = .30f,
            leftKnee = .32f + abs(c) * .12f,
            rightKnee = .36f + abs(c) * .12f,
            bounce = -abs(s2) * .72f,
            twist = b * .26f,
            bodyLean = .18f,
            headPitch = .08f,
        )

        PlayerEmote.SHRUG -> SkinPose(
            leftArm = -.72f,
            rightArm = -.72f,
            leftRoll = .76f + e * .14f,
            rightRoll = -.76f - e * .14f,
            leftElbow = -1.18f + e * .12f,
            rightElbow = -1.18f - e * .12f,
            leftForearmRoll = -.26f,
            rightForearmRoll = .26f,
            leftShoulderLift = -.65f * abs(e) - .2f,
            rightShoulderLift = -.65f * abs(e) - .2f,
            headRoll = e * .18f,
            headPitch = -.06f,
            tilt = c * .06f,
        )

        PlayerEmote.FLOAT -> SkinPose(
            leftRoll = .74f + e * .15f,
            rightRoll = -.74f - e * .15f,
            leftElbow = -.26f,
            rightElbow = -.26f,
            leftLeg = .18f + e * .16f,
            rightLeg = .08f - e * .16f,
            leftKnee = .30f + c * .12f,
            rightKnee = .20f - c * .12f,
            bounce = -2.5f - (e + 1f) * .68f,
            bodyLean = .10f,
            headPitch = -.08f,
            capeLift = .24f + abs(s) * .08f,
        )

        PlayerEmote.VICTORY -> SkinPose(
            leftRoll = 2.66f + e * .14f,
            leftElbow = -.28f + s2 * .12f,
            leftForearmRoll = .18f,
            leftShoulderLift = -.48f,
            rightRoll = -.42f,
            rightArm = -.25f,
            rightElbow = -.62f,
            leftLegRoll = -.12f,
            rightLegRoll = .12f,
            leftKnee = .24f * abs(s),
            bounce = -abs(s) * 1.25f,
            twist = -.18f,
            headRoll = -.14f,
            headPitch = -.12f,
            hipShiftX = .42f,
        )

        PlayerEmote.SIDE_STEP -> SkinPose(
            leftLeg = e * .72f,
            rightLeg = -e * .72f,
            leftLegRoll = -.20f * abs(e),
            rightLegRoll = .20f * abs(e),
            leftKnee = .26f * abs(e),
            rightKnee = .26f * abs(e),
            leftRoll = .48f + e * .28f,
            rightRoll = -.48f + e * .28f,
            leftElbow = -.40f,
            rightElbow = -.40f,
            twist = e * .18f,
            hipShiftX = e * .85f,
            bounce = -abs(c) * .80f,
        )

        PlayerEmote.LOOK_AROUND -> SkinPose(
            headYaw = e * .68f,
            headPitch = c2 * .12f,
            headRoll = e * .08f,
            rightArm = -.22f,
            rightElbow = -.46f,
            leftArm = e * .06f,
            twist = e * .18f,
        )

        PlayerEmote.BOUNCE -> SkinPose(
            leftRoll = .92f + e * .26f,
            rightRoll = -.92f - e * .26f,
            leftElbow = -.36f,
            rightElbow = -.36f,
            leftKnee = .48f * maxOf(0f, -s),
            rightKnee = .48f * maxOf(0f, -s),
            bounce = -abs(s) * 3.15f,
            headPitch = -e * .10f,
            capeLift = .24f * abs(s) + .06f,
        )

        // Multi-beat heroic Launch Takeoff & Power-Up Choreography triggered automatically while Play is launching!
        PlayerEmote.ROCKET_HYPE -> {
            val u = ((phase / (PI * 2.0).toFloat()) % 1f + 1f) % 1f
            fun smooth(t: Float): Float {
                val c0 = t.coerceIn(0f, 1f)
                return c0 * c0 * (3f - 2f * c0)
            }
            when {
                // Phase A (0.00..0.10): Quick power crouch anticipation
                u < 0.10f -> {
                    val k = smooth(u / 0.10f)
                    SkinPose(
                        leftArm = 0.25f * k,
                        rightArm = 0.25f * k,
                        leftRoll = 0.45f + 0.65f * k,
                        rightRoll = -0.45f - 0.65f * k,
                        leftElbow = -0.75f * k,
                        rightElbow = -0.75f * k,
                        leftKnee = 0.62f * k,
                        rightKnee = 0.62f * k,
                        leftLeg = -0.18f * k,
                        rightLeg = 0.18f * k,
                        bounce = 0.75f * k,
                        bodyLean = 0.22f * k,
                        headPitch = 0.14f * k,
                        capeLift = 0.12f,
                    )
                }
                // Phase B (0.10..0.52): Explosive Skyward Rocket Leap + Victory Spin + Fist Pump
                u < 0.52f -> {
                    val k = smooth((u - 0.10f) / 0.42f)
                    val arc = sin(k * PI.toFloat())
                    val spin = k * (PI * 2.0).toFloat()
                    SkinPose(
                        leftArm = -1.15f * arc - 0.45f,
                        rightArm = -1.35f * arc - 0.45f,
                        leftRoll = 2.15f + arc * 0.55f,
                        rightRoll = -2.15f - arc * 0.55f,
                        leftElbow = -0.35f + sin(k * PI.toFloat() * 2f) * 0.18f,
                        rightElbow = -0.35f - sin(k * PI.toFloat() * 2f) * 0.18f,
                        leftForearmRoll = 0.18f * arc,
                        rightForearmRoll = -0.18f * arc,
                        leftShoulderLift = -0.58f * arc - 0.12f,
                        rightShoulderLift = -0.58f * arc - 0.12f,
                        leftLeg = -0.28f * arc,
                        rightLeg = 0.24f * arc,
                        leftKnee = 0.56f * arc + 0.14f,
                        rightKnee = 0.34f * arc + 0.14f,
                        leftLegRoll = -0.14f,
                        rightLegRoll = 0.14f,
                        bounce = -arc * 4.4f,
                        twist = spin,
                        headPitch = -0.26f * arc,
                        headRoll = cos(k * PI.toFloat()) * 0.10f,
                        bodyLean = -0.10f * arc,
                        capeLift = 0.34f + arc * 0.24f,
                    )
                }
                // Phase C (0.52..0.84): Heroic Hover-Pump & Alternating Power Fist Celebration
                u < 0.84f -> {
                    val k = smooth((u - 0.52f) / 0.32f)
                    val pump = sin(k * PI.toFloat() * 2f)
                    SkinPose(
                        leftArm = -1.05f + pump * 0.42f,
                        rightArm = -1.05f - pump * 0.42f,
                        leftRoll = 2.05f + abs(pump) * 0.36f,
                        rightRoll = -2.05f - abs(pump) * 0.36f,
                        leftElbow = -0.52f + pump * 0.26f,
                        rightElbow = -0.52f - pump * 0.26f,
                        leftForearmRoll = pump * 0.24f,
                        rightForearmRoll = -pump * 0.24f,
                        leftShoulderLift = -0.42f,
                        rightShoulderLift = -0.42f,
                        leftLeg = -0.12f,
                        rightLeg = 0.16f,
                        leftKnee = 0.24f + abs(pump) * 0.18f,
                        rightKnee = 0.24f + abs(pump) * 0.18f,
                        bounce = -1.6f - sin(k * PI.toFloat()) * 1.1f,
                        twist = pump * 0.26f,
                        headPitch = -0.16f,
                        headYaw = pump * 0.18f,
                        bodyRoll = pump * 0.08f,
                        capeLift = 0.28f + abs(pump) * 0.10f,
                    )
                }
                // Phase D (0.84..1.00): Soft Athletic Landing & Ready Stance
                else -> {
                    val k = smooth((u - 0.84f) / 0.16f)
                    val inv = 1f - k
                    SkinPose(
                        leftArm = -0.45f * inv,
                        rightArm = -0.45f * inv,
                        leftRoll = 0.45f + 1.4f * inv,
                        rightRoll = -0.45f - 1.4f * inv,
                        leftElbow = -0.35f,
                        rightElbow = -0.35f,
                        leftKnee = 0.20f + sin(k * PI.toFloat()) * 0.35f,
                        rightKnee = 0.20f + sin(k * PI.toFloat()) * 0.35f,
                        bounce = -1.2f * inv + sin(k * PI.toFloat()) * 0.45f,
                        bodyLean = 0.08f * sin(k * PI.toFloat()),
                        capeLift = 0.14f + 0.12f * inv,
                    )
                }
            }
        }

        // Expressive "Gathering / Channeling Data" pose played automatically while a download is active
        PlayerEmote.DOWNLOADING -> SkinPose(
            leftArm = -0.92f + e * 0.18f,
            rightArm = -0.92f - e * 0.18f,
            leftRoll = 0.32f + abs(s) * 0.12f,
            rightRoll = -0.32f - abs(s) * 0.12f,
            leftElbow = -0.88f + c * 0.22f,
            rightElbow = -0.88f - c * 0.22f,
            leftForearmRoll = -0.18f + e * 0.10f,
            rightForearmRoll = 0.18f - e * 0.10f,
            leftShoulderLift = -0.20f - abs(s) * 0.15f,
            rightShoulderLift = -0.20f - abs(c) * 0.15f,
            leftKnee = 0.14f + abs(s) * 0.08f,
            rightKnee = 0.14f + abs(c) * 0.08f,
            bounce = -0.65f - abs(s) * 0.45f,
            twist = e * 0.14f,
            headPitch = -0.18f + c * 0.08f,
            headYaw = e * 0.20f,
            headRoll = s * 0.07f,
            capeLift = 0.16f + abs(s) * 0.06f,
        )
    }
}

internal data class SkinFace3D(val corners: List<SkinPoint>, val uv: SkinUv, val depth: Float, val material: Int = 0, val light: Float = 1f)

private enum class SkinPartKind { HEAD, TORSO, LIMB }

private data class SkinBox(
    val x: Float,
    val y: Float,
    val z: Float,
    val w: Int,
    val h: Int,
    val d: Int,
    val u: Int,
    val v: Int,
    val grow: Float = 0f,
    val swing: Float = 0f,
    val roll: Float = 0f,
    val material: Int = 0,
    val atlasY: Int = 0,
    val shoulderY: Float? = null,
    val elbow: Float = 0f,
    val forearmRoll: Float = 0f,
    val liftY: Float = 0f,
    val pivotZ: Float = 0f,
    val kind: SkinPartKind = SkinPartKind.LIMB,
)

/** Visible, back-to-front textured cube faces; the model is rotated in true 3D before orthographic projection. */
internal fun skinFaces3D(
    yaw: Float,
    pitch: Float,
    phase: Float,
    slim: Boolean,
    modern: Boolean,
    emote: PlayerEmote = PlayerEmote.IDLE,
    cape: Boolean = false
): List<SkinFace3D> {
    val arm = if (slim) 3 else 4
    val pose = playerPose(emote, phase)
    val parts = mutableListOf(
        // Head & Hat
        SkinBox(-4f, 0f, -4f, 8, 8, 8, 0, 0, kind = SkinPartKind.HEAD),
        // Torso
        SkinBox(-4f, 8f, -2f, 8, 12, 4, 16, 16, kind = SkinPartKind.TORSO),
        // Left Arm (upper + forearm)
        SkinBox((-4 - arm).toFloat(), 8f, -2f, arm, 6, 4, 40, 16, swing = pose.leftArm, roll = pose.leftRoll, liftY = pose.leftShoulderLift),
        SkinBox((-4 - arm).toFloat(), 14f, -2f, arm, 6, 4, 40, 16, swing = pose.leftArm, roll = pose.leftRoll, atlasY = 6, shoulderY = 8f, elbow = pose.leftElbow, forearmRoll = pose.leftForearmRoll, liftY = pose.leftShoulderLift),
        // Right Arm (upper + forearm)
        SkinBox(4f, 8f, -2f, arm, 6, 4, if (modern) 32 else 40, if (modern) 48 else 16, swing = pose.rightArm, roll = pose.rightRoll, liftY = pose.rightShoulderLift),
        SkinBox(4f, 14f, -2f, arm, 6, 4, if (modern) 32 else 40, if (modern) 48 else 16, swing = pose.rightArm, roll = pose.rightRoll, atlasY = 6, shoulderY = 8f, elbow = pose.rightElbow, forearmRoll = pose.rightForearmRoll, liftY = pose.rightShoulderLift),
        // Left Leg (thigh + shin with knee)
        SkinBox(-4f, 20f, -2f, 4, 6, 4, 0, 16, swing = pose.leftLeg, roll = pose.leftLegRoll),
        SkinBox(-4f, 26f, -2f, 4, 6, 4, 0, 16, swing = pose.leftLeg, roll = pose.leftLegRoll, atlasY = 6, shoulderY = 20f, elbow = pose.leftKnee),
        // Right Leg (thigh + shin with knee)
        SkinBox(0f, 20f, -2f, 4, 6, 4, if (modern) 16 else 0, if (modern) 48 else 16, swing = pose.rightLeg, roll = pose.rightLegRoll),
        SkinBox(0f, 26f, -2f, 4, 6, 4, if (modern) 16 else 0, if (modern) 48 else 16, swing = pose.rightLeg, roll = pose.rightLegRoll, atlasY = 6, shoulderY = 20f, elbow = pose.rightKnee),
        // Hat layer (present on both 64x64 and 64x32 formats)
        SkinBox(-4f, 0f, -4f, 8, 8, 8, 32, 0, grow = 0.45f, kind = SkinPartKind.HEAD),
    )
    if (modern) parts.addAll(
        listOf(
            SkinBox(-4f, 8f, -2f, 8, 12, 4, 16, 32, grow = 0.25f, kind = SkinPartKind.TORSO),
            SkinBox((-4 - arm).toFloat(), 8f, -2f, arm, 6, 4, 40, 32, grow = 0.25f, swing = pose.leftArm, roll = pose.leftRoll, liftY = pose.leftShoulderLift),
            SkinBox((-4 - arm).toFloat(), 14f, -2f, arm, 6, 4, 40, 32, grow = 0.25f, swing = pose.leftArm, roll = pose.leftRoll, atlasY = 6, shoulderY = 8f, elbow = pose.leftElbow, forearmRoll = pose.leftForearmRoll, liftY = pose.leftShoulderLift),
            SkinBox(4f, 8f, -2f, arm, 6, 4, 48, 48, grow = 0.25f, swing = pose.rightArm, roll = pose.rightRoll, liftY = pose.rightShoulderLift),
            SkinBox(4f, 14f, -2f, arm, 6, 4, 48, 48, grow = 0.25f, swing = pose.rightArm, roll = pose.rightRoll, atlasY = 6, shoulderY = 8f, elbow = pose.rightElbow, forearmRoll = pose.rightForearmRoll, liftY = pose.rightShoulderLift),
            SkinBox(-4f, 20f, -2f, 4, 6, 4, 0, 32, grow = 0.25f, swing = pose.leftLeg, roll = pose.leftLegRoll),
            SkinBox(-4f, 26f, -2f, 4, 6, 4, 0, 32, grow = 0.25f, swing = pose.leftLeg, roll = pose.leftLegRoll, atlasY = 6, shoulderY = 20f, elbow = pose.leftKnee),
            SkinBox(0f, 20f, -2f, 4, 6, 4, 0, 48, grow = 0.25f, swing = pose.rightLeg, roll = pose.rightLegRoll),
            SkinBox(0f, 26f, -2f, 4, 6, 4, 0, 48, grow = 0.25f, swing = pose.rightLeg, roll = pose.rightLegRoll, atlasY = 6, shoulderY = 20f, elbow = pose.rightKnee),
        )
    )
    if (cape) {
        val baseLift = pose.capeLift ?: if (emote == PlayerEmote.ROCKET_HYPE || emote == PlayerEmote.JUMP || emote == PlayerEmote.CHEER) .22f else .12f
        val capeSwing = (baseLift + abs(sin(phase)) * .06f).coerceAtLeast(0.10f)
        parts.add(SkinBox(-5f, 8f, 2.05f, 10, 16, 1, 0, 0, swing = capeSwing, material = 1, pivotZ = 2.05f, kind = SkinPartKind.TORSO))
    }

    val angle = yaw + pose.twist
    val cy = cos(angle)
    val sy = sin(angle)
    val cp = cos(pitch + pose.tilt)
    val sp = sin(pitch + pose.tilt)

    val chp = cos(pose.headPitch); val shp = sin(pose.headPitch)
    val chy = cos(pose.headYaw); val shy = sin(pose.headYaw)
    val chr = cos(pose.headRoll); val shr = sin(pose.headRoll)

    val cbl = cos(pose.bodyLean); val sbl = sin(pose.bodyLean)
    val cbr = cos(pose.bodyRoll); val sbr = sin(pose.bodyRoll)

    fun transform(v: SkinPoint, part: SkinBox): SkinPoint {
        var lx: Float
        var ly: Float
        var lz: Float
        if (part.kind == SkinPartKind.HEAD) {
            // Rotate head independently around neck pivot (0, 8, 0)
            val rx0 = v.x
            val ry0 = v.y - 8f
            val rz0 = v.z
            // Head roll (Z)
            val x1 = rx0 * chr - ry0 * shr
            val y1 = rx0 * shr + ry0 * chr
            // Head pitch (X)
            val y2 = y1 * chp - rz0 * shp
            val z2 = y1 * shp + rz0 * chp
            // Head yaw (Y)
            lx = x1 * chy + z2 * shy
            lz = -x1 * shy + z2 * chy
            ly = 8f + y2
        } else {
            val pivotX = part.x + part.w / 2f
            val epY = v.y - part.y
            // Elbow / knee pitch (Y-Z)
            val bentY0 = epY * cos(part.elbow) - v.z * sin(part.elbow)
            val bentZ0 = epY * sin(part.elbow) + v.z * cos(part.elbow)
            // Forearm side-to-side wave roll (X-Y around elbow)
            val dx = v.x - pivotX
            val cfr = cos(part.forearmRoll); val sfr = sin(part.forearmRoll)
            val fx = pivotX + dx * cfr - bentY0 * sfr
            val fy = part.y + dx * sfr + bentY0 * cfr

            val shoulder = part.shoulderY ?: part.y
            val ry = fy - shoulder
            val rz = bentZ0 - part.pivotZ
            val swingY = shoulder + ry * cos(part.swing) - rz * sin(part.swing)
            val swingZ = part.pivotZ + ry * sin(part.swing) + rz * cos(part.swing)
            lx = pivotX + (fx - pivotX) * cos(part.roll) - (swingY - shoulder) * sin(part.roll)
            ly = shoulder + (fx - pivotX) * sin(part.roll) + (swingY - shoulder) * cos(part.roll) + part.liftY
            lz = swingZ
        }

        // Upper body & head follow torso lean/roll around waist (0, 20, 0)
        if (part.kind == SkinPartKind.HEAD || part.kind == SkinPartKind.TORSO || (part.shoulderY ?: part.y) <= 10f) {
            val wy = ly - 20f
            val bx = lx * cbr - wy * sbr
            val by = lx * sbr + wy * cbr
            val ly2 = by * cbl - lz * sbl
            lz = by * sbl + lz * cbl
            lx = bx + pose.hipShiftX
            ly = 20f + ly2
        } else {
            // Thighs follow subtle hip shift cleanly at the pelvis
            val legWeight = ((24f - part.y) / 12f).coerceIn(0.35f, 1f)
            lx += pose.hipShiftX * legWeight
        }

        val yy0 = (ly - 16f) + pose.bounce
        val xx = lx * cy + lz * sy
        val z1 = -lx * sy + lz * cy
        return SkinPoint(xx, yy0 * cp - z1 * sp, yy0 * sp + z1 * cp)
    }

    fun rotatedNormal(x: Float, y: Float, z: Float, part: SkinBox): SkinPoint {
        var nx: Float
        var ny: Float
        var nz: Float
        if (part.kind == SkinPartKind.HEAD) {
            val x1 = x * chr - y * shr
            val y1 = x * shr + y * chr
            val y2 = y1 * chp - z * shp
            val z2 = y1 * shp + z * chp
            nx = x1 * chy + z2 * shy
            nz = -x1 * shy + z2 * chy
            ny = y2
        } else {
            val ey = y * cos(part.elbow) - z * sin(part.elbow)
            val ez = y * sin(part.elbow) + z * cos(part.elbow)
            val cfr = cos(part.forearmRoll); val sfr = sin(part.forearmRoll)
            val fx = x * cfr - ey * sfr
            val fy = x * sfr + ey * cfr
            val yy = fy * cos(part.swing) - ez * sin(part.swing)
            val zz = fy * sin(part.swing) + ez * cos(part.swing)
            nx = fx * cos(part.roll) - yy * sin(part.roll)
            ny = fx * sin(part.roll) + yy * cos(part.roll)
            nz = zz
        }
        if (part.kind == SkinPartKind.HEAD || part.kind == SkinPartKind.TORSO || (part.shoulderY ?: part.y) <= 10f) {
            val bx = nx * cbr - ny * sbr
            val by = nx * sbr + ny * cbr
            val ny2 = by * cbl - nz * sbl
            nz = by * sbl + nz * cbl
            nx = bx
            ny = ny2
        }
        val xx = nx * cy + nz * sy
        val z1 = -nx * sy + nz * cy
        return SkinPoint(xx, ny * cp - z1 * sp, ny * sp + z1 * cp)
    }

    val out = mutableListOf<SkinFace3D>()
    for (b in parts) {
        val x0 = b.x - b.grow; val x1 = b.x + b.w + b.grow
        val y0 = b.y - b.grow; val y1 = b.y + b.h + b.grow
        val z0 = b.z - b.grow; val z1 = b.z + b.d + b.grow
        fun pt(x: Float, y: Float, z: Float) = SkinPoint(x, y, z)
        fun add(nx: Float, ny: Float, nz: Float, uv: SkinUv, vararg verts: SkinPoint) {
            val rn = rotatedNormal(nx, ny, nz, b)
            if (rn.z >= 0f) return
            val p = verts.map { transform(it, b) }
            // Key light from upper-front-left for natural 3D depth as limbs & body rotate
            val key = (-rn.x * 0.28f - rn.y * 0.56f - rn.z * 0.78f).coerceIn(-0.4f, 1f)
            val light = (0.72f + key * 0.28f).coerceIn(0.68f, 1f)
            out += SkinFace3D(p, uv, p.sumOf { it.z.toDouble() }.toFloat() / 4f, b.material, light)
        }
        val u = b.u; val v = b.v; val w = b.w; val h = b.h; val d = b.d
        if (b.material == 1) {
            // Minecraft cape PNG puts the outer back artwork at (1, 1, 10, 16) and inner lining at (12, 1, 10, 16).
            add(0f, 0f, -1f, SkinUv(u + d + w + d, v + d, w, h), pt(x0, y0, z0), pt(x1, y0, z0), pt(x0, y1, z0), pt(x1, y1, z0))
            add(0f, 0f, 1f, SkinUv(u + d, v + d, w, h), pt(x1, y0, z1), pt(x0, y0, z1), pt(x1, y1, z1), pt(x0, y1, z1))
        } else {
            add(0f, 0f, -1f, SkinUv(u + d, v + d + b.atlasY, w, h), pt(x0, y0, z0), pt(x1, y0, z0), pt(x0, y1, z0), pt(x1, y1, z0))
            add(0f, 0f, 1f, SkinUv(u + d + w + d, v + d + b.atlasY, w, h), pt(x1, y0, z1), pt(x0, y0, z1), pt(x1, y1, z1), pt(x0, y1, z1))
        }
        add(-1f, 0f, 0f, SkinUv(u, v + d + b.atlasY, d, h), pt(x0, y0, z1), pt(x0, y0, z0), pt(x0, y1, z1), pt(x0, y1, z0))
        add(1f, 0f, 0f, SkinUv(u + d + w, v + d + b.atlasY, d, h), pt(x1, y0, z0), pt(x1, y0, z1), pt(x1, y1, z0), pt(x1, y1, z1))
        add(0f, -1f, 0f, SkinUv(u + d, v, w, d), pt(x0, y0, z1), pt(x1, y0, z1), pt(x0, y0, z0), pt(x1, y0, z0))
        add(0f, 1f, 0f, SkinUv(u + d + w, v, w, d), pt(x0, y1, z0), pt(x1, y1, z0), pt(x0, y1, z1), pt(x1, y1, z1))
    }

    if (emote == PlayerEmote.SIX_SEVEN) {
        val arms = listOf(
            SkinBox((-4 - arm).toFloat(), 14f, -2f, arm, 6, 4, 40, 16, swing = pose.leftArm, roll = pose.leftRoll, shoulderY = 8f, elbow = pose.leftElbow, forearmRoll = pose.leftForearmRoll, liftY = pose.leftShoulderLift),
            SkinBox(4f, 14f, -2f, arm, 6, 4, 40, 16, swing = pose.rightArm, roll = pose.rightRoll, shoulderY = 8f, elbow = pose.rightElbow, forearmRoll = pose.rightForearmRoll, liftY = pose.rightShoulderLift),
        )
        arms.forEachIndexed { index, armBox ->
            // Anchor floating badge cleanly just above the open palm rather than covering the hand
            val hand = transform(SkinPoint(armBox.x + arm / 2f, 20.6f, -3.2f), armBox)
            out += SkinFace3D(List(4) { hand }, SkinUv(0, 0, 1, 1), hand.z - 2f, 2 + index)
        }
    }
    return out.sortedByDescending { it.depth }
}
