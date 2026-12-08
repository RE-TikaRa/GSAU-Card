package com.tika.paycard.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.color.MaterialColors
import com.tika.paycard.R
import com.tika.paycard.data.Account
import com.tika.paycard.data.AccountStore
import com.tika.paycard.data.LinkParser
import com.tika.paycard.data.PayCodeManager
import com.tika.paycard.data.PayCodePolicy
import com.tika.paycard.data.PayCodeRepository
import com.tika.paycard.data.UserConsent
import com.tika.paycard.databinding.ActivityMainBinding
import com.tika.paycard.qr.QrGenerator
import com.tika.paycard.widget.PayWidgetProvider
import com.tika.paycard.work.KeepAlive
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 主界面:展示当前卡(姓名条+大二维码),账号切换与管理,粘贴链接添加,设置入口。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: AccountStore
    private lateinit var adapter: AccountAdapter
    private lateinit var appliedScheme: ColorManager.Scheme
    private var loopJob: Job? = null
    private var expiryJob: Job? = null
    private var shareJob: Job? = null
    private var qrJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!UserConsent.hasAccepted(this)) {
            startActivity(Intent(this, AgreementActivity::class.java))
            finish()
            return
        }
        ColorManager.applyOverlay(this)
        appliedScheme = ColorManager.getScheme(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemBars.apply(this, binding.root)
        store = AccountStore.get(this)

        maybeShowGuide()

        adapter = AccountAdapter(
            onClick = { index -> selectAccount(index) },
            onLongClick = { index -> showItemMenu(index) }
        )
        binding.accountList.layoutManager = LinearLayoutManager(this)
        binding.accountList.adapter = adapter

        binding.btnAdd.setOnClickListener { showAddDialog() }
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.cardQr.setOnClickListener {
            startActivity(
                Intent(this, PayActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
        binding.cardQr.setOnLongClickListener {
            if (binding.cardQr.drawable != null && shareJob?.isActive != true) {
                shareJob = lifecycleScope.launch {
                    QrShare.share(this@MainActivity, binding.root) {
                        renderCurrent()
                        adapter.submit(store.list(), store.currentIndex())
                    }
                }
            }
            true
        }
    }

    private fun maybeShowGuide() {
        val prefs = getSharedPreferences(PREFS_GUIDE, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_GUIDE_SHOWN, false)) return
        prefs.edit { putBoolean(KEY_GUIDE_SHOWN, true) }
        startActivity(Intent(this, GuideActivity::class.java))
    }

    override fun onResume() {
        super.onResume()
        if (ColorManager.getScheme(this) != appliedScheme) {
            recreate()
            return
        }
        KeepAlive.enterForeground(this)
        renderCurrent()
        adapter.submit(store.list(), store.currentIndex())
        startLoop()
    }

    override fun onPause() {
        loopJob?.cancel()
        expiryJob?.cancel()
        shareJob?.cancel()
        qrJob?.cancel()
        KeepAlive.leaveForeground(this, isChangingConfigurations)
        super.onPause()
    }

    private fun showBalance(balance: String) {
        if (balance.isNotBlank()) {
            binding.cardBalance.text = getString(R.string.balance_format, balance)
            binding.cardBalance.visibility = View.VISIBLE
        } else {
            binding.cardBalance.visibility = View.GONE
        }
    }

    private fun renderCurrent() {
        clearHintAction()
        val account = store.current()
        if (account == null) {
            qrJob?.cancel()
            expiryJob?.cancel()
            binding.cardName.text = getString(R.string.main_no_card)
            binding.cardBalance.visibility = View.GONE
            binding.cardQr.setImageDrawable(null)
            binding.cardHint.text = getString(R.string.main_add_hint)
            return
        }
        binding.cardName.text = account.displayName()
        showBalance(account.balance)
        if (account.hasFreshCode()) {
            qrJob?.cancel()
            val code = account.cachedCode
            val cachedAt = account.cachedAt
            qrJob = lifecycleScope.launch {
                val bitmap = withContext(Dispatchers.Default) {
                    QrGenerator.encode(code, QrGenerator.SIZE_CARD)
                }
                val current = store.current()
                if (isActive && current?.sameCard(account) == true && current.hasFreshCode() &&
                    current.cachedCode == code && current.cachedAt == cachedAt
                ) {
                    binding.cardQr.setImageBitmap(bitmap)
                }
            }
            scheduleExpiry(account)
            binding.cardHint.text = getString(R.string.main_tap_qr)
        } else {
            qrJob?.cancel()
            expiryJob?.cancel()
            binding.cardQr.setImageDrawable(null)
            binding.cardHint.text = getString(R.string.main_loading)
        }
    }

    private fun startLoop() {
        loopJob?.cancel()
        loopJob = lifecycleScope.launch {
            while (isActive) {
                val account = store.current()
                if (account != null) refreshCurrent(account)
                delay(PayCodePolicy.REFRESH_INTERVAL_MS)
            }
        }
    }

    private suspend fun refreshCurrent(account: Account) {
        val r = PayCodeManager.refresh(this@MainActivity, account)
        // 刷新期间可能已切换账号,只更新仍是当前账号的结果
        if (!account.sameCard(store.current())) return
        when (r) {
            is PayCodeRepository.Result.Ok -> {
                qrJob?.cancel()
                clearHintAction()
                binding.cardName.text = account.displayName()
                showBalance(r.balance)
                val bitmap = withContext(Dispatchers.Default) {
                    QrGenerator.encode(r.code, QrGenerator.SIZE_CARD)
                }
                val current = store.current()
                if (current == null || !account.sameCard(current) || !current.hasFreshCode() ||
                    current.cachedCode != r.code
                ) return
                binding.cardQr.setImageBitmap(bitmap)
                scheduleExpiry(account)
                binding.cardHint.text = getString(R.string.main_tap_qr)
                adapter.submit(store.list(), store.currentIndex())
                PayWidgetProvider.refreshAll(this@MainActivity)
            }
            is PayCodeRepository.Result.Invalid -> {
                if (!account.hasFreshCode()) binding.cardQr.setImageDrawable(null)
                showInvalidHint(account)
            }
            is PayCodeRepository.Result.Error -> {
                if (!account.hasFreshCode()) binding.cardQr.setImageDrawable(null)
                binding.cardHint.text = getString(R.string.main_fetch_failed, r.message)
            }
        }
    }

    private fun scheduleExpiry(account: Account) {
        expiryJob?.cancel()
        val remaining = account.cachedAt + PayCodePolicy.VALIDITY_MS - System.currentTimeMillis()
        expiryJob = lifecycleScope.launch {
            delay(remaining.coerceAtLeast(0L))
            expiryJob = null
            val current = store.current() ?: return@launch
            if (!account.sameCard(current)) return@launch
            if (current.hasFreshCode()) {
                val code = current.cachedCode
                val cachedAt = current.cachedAt
                val bitmap = withContext(Dispatchers.Default) {
                    QrGenerator.encode(code, QrGenerator.SIZE_CARD)
                }
                val latest = store.current()
                if (latest?.sameCard(current) != true || latest.cachedCode != code ||
                    latest.cachedAt != cachedAt
                ) return@launch
                binding.cardQr.setImageBitmap(bitmap)
                scheduleExpiry(current)
            } else {
                qrJob?.cancel()
                binding.cardQr.setImageDrawable(null)
                if (binding.cardHint.text == getString(R.string.main_tap_qr)) {
                    binding.cardHint.text = getString(R.string.main_loading)
                }
            }
        }
    }

    /** 清掉提示的可点态,恢复成普通说明文字。 */
    private fun clearHintAction() {
        binding.cardHint.setOnClickListener(null)
        binding.cardHint.isClickable = false
        binding.cardHint.setTextColor(
            ContextCompat.getColor(this, R.color.text_hint)
        )
    }

    /** 凭证失效:提示改成可点,点击进入重新绑定。 */
    private fun showInvalidHint(account: Account) {
        binding.cardHint.text = getString(R.string.main_invalid)
        binding.cardHint.setTextColor(
            MaterialColors.getColor(binding.cardHint, androidx.appcompat.R.attr.colorPrimary)
        )
        binding.cardHint.isClickable = true
        binding.cardHint.setOnClickListener { showRebindDialog(account) }
    }

    /** 用新链接替换失效卡,保留备注与列表位置。 */
    private fun showRebindDialog(invalid: Account) {
        if (store.list().none { it.sameCard(invalid) }) return
        AppDialog.input(
            context = this,
            title = getString(R.string.rebind_dialog_title, invalid.displayName()),
            message = getString(R.string.rebind_dialog_message),
            hint = getString(R.string.add_dialog_hint),
            positiveText = getString(R.string.rebind_action),
            onPositive = { link -> rebind(invalid, link) }
        )
    }

    private fun rebind(original: Account, link: String) {
        val parsed = LinkParser.parse(link)
        if (parsed == null) {
            AppDialog.notice(binding.root, getString(R.string.add_no_openid))
            return
        }
        val account = Account(openid = parsed.openid, cardId = parsed.cardId)
        lifecycleScope.launch {
            when (val r = PayCodeManager.refresh(this@MainActivity, account)) {
                is PayCodeRepository.Result.Ok -> {
                    val index = try {
                        store.replace(original, account) ?: return@launch
                    } catch (e: IllegalArgumentException) {
                        AppDialog.notice(binding.root, getString(R.string.rebind_duplicate))
                        return@launch
                    }
                    store.setCurrentIndex(index)
                    renderCurrent()
                    adapter.submit(store.list(), store.currentIndex())
                    PayWidgetProvider.refreshAll(this@MainActivity)
                    AppDialog.notice(binding.root, getString(R.string.rebind_success, account.displayName()))
                }
                is PayCodeRepository.Result.Invalid ->
                    AppDialog.notice(binding.root, getString(R.string.rebind_still_invalid))
                is PayCodeRepository.Result.Error ->
                    AppDialog.notice(binding.root, getString(R.string.add_verify_failed, r.message))
            }
        }
    }

    private fun selectAccount(index: Int) {
        shareJob?.cancel()
        store.setCurrentIndex(index)
        renderCurrent()
        startLoop()
        adapter.submit(store.list(), store.currentIndex())
        PayWidgetProvider.refreshAll(this)
    }

    private fun showAddDialog() {
        AppDialog.input(
            context = this,
            title = getString(R.string.add_dialog_title),
            message = getString(R.string.add_dialog_message),
            hint = getString(R.string.add_dialog_hint),
            positiveText = getString(R.string.add_action),
            onPositive = { link -> addFromLink(link) }
        )
    }

    private fun addFromLink(link: String) {
        val parsed = LinkParser.parse(link)
        if (parsed == null) {
            AppDialog.notice(binding.root, getString(R.string.add_no_openid))
            return
        }
        val account = Account(openid = parsed.openid, cardId = parsed.cardId)
        lifecycleScope.launch {
            when (val r = PayCodeManager.refresh(this@MainActivity, account)) {
                is PayCodeRepository.Result.Ok -> {
                    store.add(account)
                    KeepAlive.enterForeground(this@MainActivity)
                    val newIndex = store.list().indexOfFirst { it.sameCard(account) }
                    if (newIndex >= 0) store.setCurrentIndex(newIndex)
                    renderCurrent()
                    adapter.submit(store.list(), store.currentIndex())
                    PayWidgetProvider.refreshAll(this@MainActivity)
                    AppDialog.notice(binding.root, getString(R.string.add_success, account.displayName()))
                }
                is PayCodeRepository.Result.Invalid ->
                    AppDialog.notice(binding.root, getString(R.string.add_invalid))
                is PayCodeRepository.Result.Error ->
                    AppDialog.notice(binding.root, getString(R.string.add_verify_failed, r.message))
            }
        }
    }

    /** 列表项长按:弹改名/删除菜单。 */
    private fun showItemMenu(index: Int) {
        val account = store.list().getOrNull(index) ?: return
        AppDialog.menu(
            context = this,
            title = getString(R.string.item_menu_title, account.displayName()),
            items = listOf(
                getString(R.string.item_menu_rename) to { showRenameDialog(index) },
                getString(R.string.item_menu_remove) to { confirmRemove(index) }
            )
        )
    }

    private fun showRenameDialog(index: Int) {
        val account = store.list().getOrNull(index) ?: return
        AppDialog.input(
            context = this,
            title = getString(R.string.rename_dialog_title),
            message = getString(R.string.rename_dialog_message),
            hint = getString(R.string.rename_dialog_hint),
            positiveText = getString(R.string.rename_action),
            onPositive = { input ->
                store.rename(account, input.trim())
                renderCurrent()
                adapter.submit(store.list(), store.currentIndex())
                PayWidgetProvider.refreshAll(this)
            },
            initial = account.alias
        )
    }

    private fun confirmRemove(index: Int) {
        val account = store.list().getOrNull(index) ?: return
        AppDialog.confirm(
            context = this,
            title = getString(R.string.remove_dialog_title),
            message = getString(R.string.remove_dialog_message, account.displayName()),
            positiveText = getString(R.string.remove_action),
            onPositive = {
                store.removeAt(index)
                KeepAlive.enterForeground(this)
                renderCurrent()
                startLoop()
                adapter.submit(store.list(), store.currentIndex())
                PayWidgetProvider.refreshAll(this)
            }
        )
    }

    companion object {
        private const val PREFS_GUIDE = "paycard_guide"
        private const val KEY_GUIDE_SHOWN = "guide_shown"
    }
}
