package com.WCLTeam.WonderCraftLauncher.activity

import android.view.KeyEvent

/** 实体键盘：Android 键码 → GLFW 键码。 */
object WclKeyMap {
    private val reverse: Map<Int, Int> by lazy {
        val map = HashMap<Int, Int>()
        for (android in 0..KeyEvent.KEYCODE_F12) {
            glfwCode(android)?.let { map[it] = android }
        }
        map
    }

    /** GLFW 键码 → Android 键码，无对应键码时返回 0。 */
    @JvmStatic
    fun androidCode(glfw: Int): Int = reverse[glfw] ?: 0

    fun glfwCode(androidCode: Int): Int? = when (androidCode) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 65 + (androidCode - KeyEvent.KEYCODE_A)
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 48 + (androidCode - KeyEvent.KEYCODE_0)
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 290 + (androidCode - KeyEvent.KEYCODE_F1)
        KeyEvent.KEYCODE_SPACE -> 32
        KeyEvent.KEYCODE_APOSTROPHE -> 39
        KeyEvent.KEYCODE_COMMA -> 44
        KeyEvent.KEYCODE_MINUS -> 45
        KeyEvent.KEYCODE_PERIOD -> 46
        KeyEvent.KEYCODE_SLASH -> 47
        KeyEvent.KEYCODE_SEMICOLON -> 59
        KeyEvent.KEYCODE_EQUALS -> 61
        KeyEvent.KEYCODE_LEFT_BRACKET -> 91
        KeyEvent.KEYCODE_BACKSLASH -> 92
        KeyEvent.KEYCODE_RIGHT_BRACKET -> 93
        KeyEvent.KEYCODE_GRAVE -> 96
        KeyEvent.KEYCODE_ESCAPE -> 256
        KeyEvent.KEYCODE_ENTER -> 257
        KeyEvent.KEYCODE_TAB -> 258
        KeyEvent.KEYCODE_DEL -> 259
        KeyEvent.KEYCODE_FORWARD_DEL -> 261
        KeyEvent.KEYCODE_DPAD_RIGHT -> 262
        KeyEvent.KEYCODE_DPAD_LEFT -> 263
        KeyEvent.KEYCODE_DPAD_DOWN -> 264
        KeyEvent.KEYCODE_DPAD_UP -> 265
        KeyEvent.KEYCODE_SHIFT_LEFT -> 340
        KeyEvent.KEYCODE_CTRL_LEFT -> 341
        KeyEvent.KEYCODE_ALT_LEFT -> 342
        KeyEvent.KEYCODE_SHIFT_RIGHT -> 344
        KeyEvent.KEYCODE_CTRL_RIGHT -> 345
        KeyEvent.KEYCODE_ALT_RIGHT -> 346
        else -> null
    }
}
