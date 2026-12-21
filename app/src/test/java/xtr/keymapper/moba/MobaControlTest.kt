package xtr.keymapper.moba

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xtr.keymapper.IRemoteServiceCallback
import xtr.keymapper.keymap.KeymapConfig
import xtr.keymapper.keymap.KeymapProfile
import xtr.keymapper.keymap.KeymapProfiles
import xtr.keymapper.keymap.element.MobaCancel
import xtr.keymapper.keymap.element.MobaSkill
import xtr.keymapper.keymap.element.MouseWalk
import xtr.keymapper.mouse.MouseWalkHandler
import xtr.keymapper.server.IInputInterface
import xtr.keymapper.server.InputService
import xtr.keymapper.server.event.KeyEventHandler
import xtr.keymapper.server.event.KeyEventHandler.KeyEvent
import xtr.keymapper.server.event.MouseEventHandler
import xtr.keymapper.server.pid.PidProvider
import xtr.keymapper.server.pid.PointerId

class MobaControlTest {

    private data class RecordedEvent(
        val x: Float,
        val y: Float,
        val action: Int,
        val pointerId: Int
    )

    private class FakeInputInterface(
        private val profile: KeymapProfile = KeymapProfile(),
        private val config: KeymapConfig = KeymapConfig(null)
    ) : IInputInterface {
        val events = mutableListOf<RecordedEvent>()
        override val keyEventHandler: KeyEventHandler = KeyEventHandler(this)
        override val mouseEventHandler: MouseEventHandler = MouseEventHandler(this).apply {
            width = 1920
            height = 1080
            x1 = 1300
            y1 = 561
        }
        override val keymapConfig: KeymapConfig get() = config
        override val keymapProfile: KeymapProfile get() = profile
        override val callback: IRemoteServiceCallback
            get() = throw UnsupportedOperationException()

        override fun injectEvent(x: Float, y: Float, action: Int, pointerId: Int) {
            events.add(RecordedEvent(x, y, action, pointerId))
        }

        override fun injectHoverEvent(x: Float, y: Float, pointerId: Int) {}
        override fun injectRightClickEvent(x: Float, y: Float, pointerId: Int, pressed: Boolean) {}
        override fun injectMiddleClickEvent(x: Float, y: Float, pointerId: Int, pressed: Boolean) {}
        override fun injectScroll(x: Float, y: Float, value: Float) {}
        override fun pauseResumeKeymap() {}
        override fun moveCursorX(x: Int) {}
        override fun moveCursorY(y: Int) {}
        override fun hideCursor() {}
        override fun showCursor() {}
        override fun toggleKeyboardBlock() {}
        override val isKeyboardBlocked: Boolean get() = false
    }

    private fun keyEvent(code: String, action: Int) = KeyEvent().apply {
        this.code = code
        this.action = action
    }

    @Test
    fun dynamicPidProviderNeverCollidesWithReservedKeyboardOrMouseIds() {
        val pidProvider = PidProvider(PidProvider.DYNAMIC_BASE_ID)
        for (i in 0 until 200) {
            val pid = pidProvider.getPid("KEY_Q")
            assertTrue("Dynamic PID must stay >= 100 (got $pid)", pid >= PidProvider.DYNAMIC_BASE_ID)
            pidProvider.releasePidFor("KEY_Q")
        }
        val first = pidProvider.getPid("KEY_W")
        pidProvider.releasePidFor("KEY_W")
        val second = pidProvider.getPid("KEY_W")
        assertNotEquals("Releasing and re-acquiring PID must issue a distinct ID", first, second)
    }

    @Test
    fun mobaSkillConfigParsingIsBackwardsCompatible() {
        val profile = KeymapProfiles.parse(
            setOf(
                "MOBA_SKILL KEY_Q 1500.0 900.0 120.0",
                "MOBA_SKILL KEY_W 1600.0 800.0 120.0 1.25",
                "MOBA_SKILL KEY_E 1700.0 700.0 130.0 1.0 1",
                "MOBA_SKILL KEY_R 1800.0 600.0 130.0 1.0 2"
            )
        )
        val byCode = profile.mobaSkills.associateBy { it.code }
        assertEquals(MobaSkill.CAST_MODE_INDICATOR, byCode["KEY_Q"]!!.castMode)
        assertEquals(1.0f, byCode["KEY_Q"]!!.sensitivity, 0.001f)
        assertEquals(MobaSkill.CAST_MODE_INDICATOR, byCode["KEY_W"]!!.castMode)
        assertEquals(1.25f, byCode["KEY_W"]!!.sensitivity, 0.001f)
        assertEquals(MobaSkill.CAST_MODE_QUICK, byCode["KEY_E"]!!.castMode)
        assertEquals(MobaSkill.CAST_MODE_TAP, byCode["KEY_R"]!!.castMode)
    }

    @Test
    fun quickCastSkillFiresTowardCursorOnKeyDown() {
        val profile = KeymapProfile().apply {
            mobaSkills.add(MobaSkill("KEY_Q", 1500f, 900f, 120f, 1.0f, MobaSkill.CAST_MODE_QUICK))
        }
        val input = FakeInputInterface(profile)
        // Cursor directly to the right of AoV hero center (960, 561.6)
        input.mouseEventHandler.x1 = 1500
        input.mouseEventHandler.y1 = 562

        val handler = MobaSkillHandler(profile)
        val pidProvider = PidProvider(PidProvider.DYNAMIC_BASE_ID)

        assertTrue(handler.handleEvent(keyEvent("KEY_Q", InputService.DOWN), input, pidProvider, null))
        assertTrue(input.events.size >= 3)
        assertEquals(InputService.DOWN, input.events.first().action)
        assertEquals(1500f, input.events.first().x, 0.01f)
        assertEquals(InputService.UP, input.events.last().action)
        assertTrue("Quick cast must swipe right toward cursor", input.events.last().x > 1550f)
        assertFalse("Quick cast must complete without leaving an active skill", handler.isSkillActive())
    }

    @Test
    fun tapCastSkillTapsSkillCenterWithoutDragging() {
        val profile = KeymapProfile().apply {
            mobaSkills.add(MobaSkill("KEY_W", 1600f, 820f, 120f, 1.0f, MobaSkill.CAST_MODE_TAP))
        }
        val input = FakeInputInterface(profile)
        val handler = MobaSkillHandler(profile)
        val pidProvider = PidProvider(PidProvider.DYNAMIC_BASE_ID)

        handler.handleEvent(keyEvent("KEY_W", InputService.DOWN), input, pidProvider, null)
        handler.onMouseMove(200, 200, input)
        handler.handleEvent(keyEvent("KEY_W", InputService.UP), input, pidProvider, null)

        assertEquals(2, input.events.size)
        assertEquals(InputService.DOWN, input.events[0].action)
        assertEquals(1600f, input.events[0].x, 0.01f)
        assertEquals(820f, input.events[0].y, 0.01f)
        assertEquals(InputService.UP, input.events[1].action)
        assertEquals(1600f, input.events[1].x, 0.01f)
        assertEquals(820f, input.events[1].y, 0.01f)
    }

    @Test
    fun fastComboFinalizesPreviousSkillAndStartsNextWithFreshPid() {
        val profile = KeymapProfile().apply {
            mobaSkills.add(MobaSkill("KEY_Q", 1500f, 900f, 120f, 1.0f, MobaSkill.CAST_MODE_INDICATOR))
            mobaSkills.add(MobaSkill("KEY_W", 1650f, 750f, 120f, 1.0f, MobaSkill.CAST_MODE_INDICATOR))
        }
        val input = FakeInputInterface(profile)
        val handler = MobaSkillHandler(profile)
        val pidProvider = PidProvider(PidProvider.DYNAMIC_BASE_ID)

        handler.handleEvent(keyEvent("KEY_Q", InputService.DOWN), input, pidProvider, null)
        val pidQ = input.events.first().pointerId

        handler.handleEvent(keyEvent("KEY_W", InputService.DOWN), input, pidProvider, null)
        val upQ = input.events.firstOrNull { it.pointerId == pidQ && it.action == InputService.UP }
        val downW = input.events.lastOrNull { it.action == InputService.DOWN }

        assertTrue("Previous skill Q must receive UP before W starts", upQ != null)
        assertTrue("Next skill W must receive DOWN", downW != null)
        assertNotEquals("Combo skills must use distinct PIDs", pidQ, downW!!.pointerId)
    }

    @Test
    fun rightClickCancelReleasesIndicatorSkillAndWalkStartsImmediately() {
        val profile = KeymapProfile().apply {
            mobaSkills.add(MobaSkill("KEY_Q", 1500f, 900f, 120f, 1.0f, MobaSkill.CAST_MODE_INDICATOR))
            mobaCancel = MobaCancel(1680f, 230f, 90f)
        }
        val input = FakeInputInterface(profile)
        val handler = MobaSkillHandler(profile)
        val pidProvider = PidProvider(PidProvider.DYNAMIC_BASE_ID)

        handler.handleEvent(keyEvent("KEY_Q", InputService.DOWN), input, pidProvider, null)
        assertTrue(handler.isSkillActive())

        val cancelled = handler.cancelActiveSkill(input, pidProvider)
        assertTrue(cancelled)
        assertFalse(handler.isSkillActive())
        assertEquals(InputService.UP, input.events.last().action)
        assertEquals(1680f, input.events.last().x, 0.01f)
        assertEquals(230f, input.events.last().y, 0.01f)
    }

    @Test
    fun mouseWalkAndMobaCameraUseIndependentPointersAndSyncedHeroCenter() {
        val walkConfig = MouseWalk(arrayOf(MouseWalk.TAG, "260", "820", "110"))
        val input = FakeInputInterface()
        val walk = MouseWalkHandler(walkConfig).apply {
            setInterface(input)
            setDimensions(1920, 1080)
        }
        val camera = MobaCameraHandler(null).apply {
            setInterface(input)
            setDimensions(1920, 1080)
        }

        // Click directly on AoV hero feet (960, 561.6) stays inside stop deadzone
        walk.moveTo(960, 562, continuousHold = true)
        assertTrue("Clicking right on hero feet should not start walking", input.events.isEmpty())

        // Walk right and pan camera simultaneously on independent pointers
        walk.moveTo(1400, 562, continuousHold = true)
        Thread.sleep(20)
        camera.startPan(1400, 562)
        camera.onMouseMove(1500, 500)
        camera.stop()
        walk.shutdown()

        assertTrue(input.events.any { it.pointerId == PointerId.pid2.id && it.action == InputService.DOWN })
        assertTrue(input.events.any { it.pointerId == PointerId.pid2.id && it.action == InputService.MOVE })
        assertTrue(input.events.any { it.pointerId == PointerId.pid3.id && it.action == InputService.DOWN })
        assertTrue(input.events.any { it.pointerId == PointerId.pid3.id && it.action == InputService.UP })
        assertTrue(input.events.any { it.pointerId == PointerId.pid2.id && it.action == InputService.UP })
    }

    @Test
    fun rightClickWidgetInjectsBothDownAndUpWithoutFallingBackToBack() {
        val profile = KeymapProfile().apply {
            rightClick = xtr.keymapper.keymap.element.Key().apply {
                x = 1450f
                y = 850f
            }
        }
        val config = KeymapConfig(null).apply { rightClickMouseAim = true }
        val input = FakeInputInterface(profile, config)
        input.mouseEventHandler.init(1920, 1080)

        input.mouseEventHandler.handleEvent(xtr.keymapper.InputEventCodes.BTN_RIGHT, InputService.DOWN)
        input.mouseEventHandler.handleEvent(xtr.keymapper.InputEventCodes.BTN_RIGHT, InputService.UP)

        assertEquals(2, input.events.size)
        assertEquals(InputService.DOWN, input.events[0].action)
        assertEquals(1450f, input.events[0].x, 0.01f)
        assertEquals(850f, input.events[0].y, 0.01f)
        assertEquals(InputService.UP, input.events[1].action)
        assertEquals(1450f, input.events[1].x, 0.01f)
        assertEquals(850f, input.events[1].y, 0.01f)
    }
}
