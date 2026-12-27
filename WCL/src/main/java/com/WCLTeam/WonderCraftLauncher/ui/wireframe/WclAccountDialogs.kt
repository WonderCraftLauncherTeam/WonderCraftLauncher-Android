package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.Toast
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.WCL.launcher.core.auth.GameProfile

/** 账户菜单与外置登录对话框。 */
class WclAccountDialogs(
    private val activity: Activity,
    private val onOffline: () -> Unit,
    private val onChanged: () -> Unit,
) {
    fun showMenu() {
        val accounts = WclAuthlibStore.list(activity)
        val active = WclAuthlibStore.active(activity)
        val msAccounts = WclMicrosoftStore.list(activity)
        val msActive = WclMicrosoftStore.active(activity)
        val items = mutableListOf<Pair<String, () -> Unit>>()
        msAccounts.forEach { account ->
            val mark = if (account.key == msActive?.key) "✓ " else ""
            items += "$mark${account.profileName}（微软）" to {
                WclMicrosoftStore.activate(activity, account.key)
                onChanged()
            }
        }
        items += "添加微软账户（正版）" to { showMicrosoftLogin() }
        accounts.forEach { account ->
            val mark = if (account.key == active?.key) "✓ " else ""
            items += "$mark${account.profileName}（${account.serverName}）" to {
                WclAuthlibStore.activate(activity, account.key)
                onChanged()
            }
        }
        items += "添加外置登录账户（皮肤站）" to { showLogin() }
        items += "离线账户" to onOffline
        if (msActive != null) {
            items += "删除当前微软账户" to {
                WclMicrosoftStore.remove(activity, msActive.key)
                onChanged()
            }
        }
        if (active != null) {
            items += "删除当前外置登录账户" to {
                WclAuthlibStore.remove(activity, active.key)
                onChanged()
            }
        }
        AlertDialog.Builder(activity)
            .setTitle("账户")
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 微软设备码登录：显示验证码，由用户在浏览器中输入，后台轮询等待结果。 */
    private fun showMicrosoftLogin() {
        val handle = WclMicrosoftBridge.LoginHandle()
        var dialog: AlertDialog? = null
        fun toast(msg: String) = Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
        val waiting = AlertDialog.Builder(activity)
            .setTitle("微软登录")
            .setMessage("正在向微软获取验证码…")
            .setNeutralButton("打开网页", null)
            .setNegativeButton("取消") { _, _ -> handle.cancel() }
            .setOnCancelListener { handle.cancel() }
            .create()
        dialog = waiting
        waiting.show()
        // 获取验证码前先隐藏；点击时不关闭对话框
        waiting.getButton(AlertDialog.BUTTON_NEUTRAL)?.visibility = android.view.View.GONE
        Thread {
            val result = runCatching {
                WclMicrosoftBridge.login(activity, handle) { code ->
                    activity.runOnUiThread {
                        if (handle.cancelled || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("code", code.userCode))
                        waiting.setMessage(
                            "1. 点击“打开网页”（或使用浏览器手动打开 ${code.verificationUri}）\n" +
                                "2. 输入验证码：${code.userCode}（已复制）\n" +
                                "3. 登录微软账户并确认，启动器将自动继续",
                        )
                        val open = waiting.getButton(AlertDialog.BUTTON_NEUTRAL)
                        open?.visibility = android.view.View.VISIBLE
                        open?.setOnClickListener {
                            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(code.verificationUri))) }
                                .onFailure { toast("未找到可用的浏览器，请手动打开 ${code.verificationUri}") }
                        }
                    }
                }
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                dialog?.dismiss()
                result.onSuccess { account ->
                    toast("已登录：${account.profileName}")
                    onChanged()
                }.onFailure {
                    if (handle.cancelled || it is kotlinx.coroutines.CancellationException) return@onFailure
                    Log.w(TAG, "microsoft login failed: ${it.javaClass.simpleName}")
                    showError(it.message ?: it.javaClass.simpleName) {}
                }
            }
        }.start()
    }

    private fun showLogin(server: String = DEFAULT_SERVER, username: String = "") {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        fun field(hintText: String, value: String, type: Int) = EditText(activity).apply {
            hint = hintText
            setText(value)
            inputType = type
            // 横屏下避免输入法遮挡整个对话框
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        val serverInput = field("认证服务器地址", server, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val userInput = field("邮箱或用户名", username, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val passwordInput = field("密码", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
            addView(serverInput)
            addView(userInput)
            addView(passwordInput)
        }
        AlertDialog.Builder(activity)
            .setTitle("外置登录")
            .setView(ScrollView(activity).apply { addView(content) })
            .setPositiveButton("登录") { _, _ ->
                val address = serverInput.text.toString().trim()
                val name = userInput.text.toString().trim()
                val password = passwordInput.text.toString()
                if (address.isEmpty() || name.isEmpty() || password.isEmpty()) {
                    showError("请填写全部三项") { showLogin(address, name) }
                } else {
                    login(address, name, password)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun login(server: String, username: String, password: String) {
        background(
            "正在登录…",
            work = { WclAuthlibBridge.login(activity, server, username, password) },
            onError = { showLogin(server, username) },
        ) { login ->
            val bound = login.tokens.selected
            if (bound != null) {
                finish(login, bound)
            } else {
                pickProfile(login.tokens.available) { finish(login, it) }
            }
        }
    }

    private fun pickProfile(profiles: List<GameProfile>, onPick: (GameProfile) -> Unit) {
        if (profiles.size == 1) return onPick(profiles.first())
        AlertDialog.Builder(activity)
            .setTitle("选择角色")
            .setItems(profiles.map { it.name }.toTypedArray()) { _, which -> onPick(profiles[which]) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun finish(login: WclAuthlibBridge.Login, profile: GameProfile) {
        background("正在保存账户…", work = { WclAuthlibBridge.finishLogin(activity, login, profile) }) {
            onChanged()
        }
    }

    private fun <T> background(
        message: String,
        work: () -> T,
        onError: () -> Unit = {},
        onSuccess: (T) -> Unit,
    ) {
        val progress = AlertDialog.Builder(activity).setMessage(message).setCancelable(false).show()
        Thread {
            val result = runCatching(work)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                progress.dismiss()
                result.onSuccess(onSuccess).onFailure {
                    Log.w(TAG, "$message failed: ${it.message}")
                    showError(it.message ?: it.javaClass.simpleName, onError)
                }
            }
        }.start()
    }

    private fun showError(message: String, then: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle("登录失败")
            .setMessage(message)
            .setPositiveButton("确定") { _, _ -> then() }
            .show()
    }

    private companion object {
        const val TAG = "WclAuthlib"
        const val DEFAULT_SERVER = "littleskin.cn"
    }
}
