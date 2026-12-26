package com.custom.simautodns

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CompoundButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs

    private lateinit var tvPermission: TextView
    private lateinit var groupAdb: View
    private lateinit var tvNetwork: TextView
    private lateinit var tvDataSub: TextView
    private lateinit var tvDnsMode: TextView
    private lateinit var tvDnsHost: TextView
    private lateinit var switchMaster: CompoundButton
    private lateinit var switchHideRecents: CompoundButton
    private lateinit var tvTargetSub: TextView
    private lateinit var tilDotHost: TextInputLayout
    private lateinit var etDotHost: MaterialAutoCompleteTextView
    private lateinit var dnsAdapter: DnsChoiceAdapter
    private lateinit var tvLogs: TextView
    private lateinit var btnTestDns: Button
    private lateinit var tvTestResult: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.KEY_LOGS) runOnUiThread { refreshLogs() }
    }

    // The result is ignored on purpose: the service works (silently) even if notifications are denied.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val switchListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        onMasterToggled(checked)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        tvPermission = findViewById(R.id.tvPermission)
        groupAdb = findViewById(R.id.groupAdb)
        tvNetwork = findViewById(R.id.tvNetwork)
        tvDataSub = findViewById(R.id.tvDataSub)
        tvDnsMode = findViewById(R.id.tvDnsMode)
        tvDnsHost = findViewById(R.id.tvDnsHost)
        switchMaster = findViewById(R.id.switchMaster)
        switchHideRecents = findViewById(R.id.switchHideRecents)
        tvTargetSub = findViewById(R.id.tvTargetSub)
        tilDotHost = findViewById(R.id.tilDotHost)
        etDotHost = findViewById(R.id.etDotHost)
        tvLogs = findViewById(R.id.tvLogs)
        btnTestDns = findViewById(R.id.btnTestDns)
        tvTestResult = findViewById(R.id.tvTestResult)

        findViewById<Button>(R.id.btnCopyCommand).setOnClickListener { copyAdbCommand() }
        findViewById<Button>(R.id.btnRunOnce).setOnClickListener { runOnce() }
        findViewById<Button>(R.id.btnBindCurrent).setOnClickListener { bindCurrentSim() }
        findViewById<Button>(R.id.btnSaveDns).setOnClickListener { saveDotHost() }
        findViewById<Button>(R.id.btnBattery).setOnClickListener { openBatterySettings() }
        findViewById<Button>(R.id.btnAppDetails).setOnClickListener { openAppDetails() }
        btnTestDns.setOnClickListener { testDns() }

        setupDnsDropdown()
        etDotHost.setText(prefs.dotHost, false)
        etDotHost.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveDotHost(); true
            } else false
        }

        switchMaster.isChecked = prefs.masterEnabled
        switchMaster.setOnCheckedChangeListener(switchListener)

        switchHideRecents.isChecked = prefs.hideFromRecents
        applyHideFromRecents(prefs.hideFromRecents)
        switchHideRecents.setOnCheckedChangeListener { _, checked ->
            prefs.hideFromRecents = checked
            applyHideFromRecents(checked)
        }

        // Make sure the service is running if the switch was left on (e.g. after it was killed).
        if (prefs.masterEnabled) DnsSwitchService.start(this, "打开应用")
    }

    override fun onResume() {
        super.onResume()
        prefs.registerListener(prefListener)
        setSwitchSilently(prefs.masterEnabled)
        refreshTarget()
        refreshLogs()
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        prefs.unregisterListener(prefListener)
        super.onPause()
    }

    // ---- Status -------------------------------------------------------------

    private fun refreshStatus() {
        val granted = DnsController.hasWritePermission(this)
        tvPermission.text = "${getString(R.string.label_permission)}：" +
            getString(if (granted) R.string.perm_granted else R.string.perm_denied)
        tvPermission.setTextColor(
            ContextCompat.getColor(this, if (granted) R.color.ok_green else R.color.warn_red)
        )
        groupAdb.visibility = if (granted) View.GONE else View.VISIBLE

        val net = DnsController.readNetState(this)
        val netLabel = when (net.type) {
            DnsController.NetType.WIFI -> getString(R.string.net_wifi)
            DnsController.NetType.CELLULAR -> getString(R.string.net_cellular)
            DnsController.NetType.NONE -> getString(R.string.net_none)
        }
        tvNetwork.text = "${getString(R.string.label_network)}：$netLabel"

        val sub = DnsController.currentDataSubId(this)
        tvDataSub.text = "${getString(R.string.label_data_sub)}：" +
            if (sub >= 0) sub.toString() else getString(R.string.unknown)

        tvDnsMode.text = "${getString(R.string.label_dns_mode)}：" +
            DnsController.modeLabel(this, DnsController.readMode(this))
        val spec = DnsController.readSpecifier(this)
        tvDnsHost.text = "${getString(R.string.label_dns_host)}：" +
            if (spec.isNullOrBlank()) getString(R.string.not_set) else spec
    }

    private fun refreshTarget() {
        val target = prefs.targetSubId
        tvTargetSub.text = if (target == SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            getString(R.string.target_unbound)
        } else {
            "${getString(R.string.label_target_sub)}：$target"
        }
    }

    private fun refreshLogs() {
        val logs = prefs.logs()
        tvLogs.text = if (logs.isEmpty()) getString(R.string.logs_empty) else logs.joinToString("\n")
    }

    // ---- Actions ------------------------------------------------------------

    private fun onMasterToggled(checked: Boolean) {
        prefs.masterEnabled = checked
        if (checked) {
            maybeRequestNotificationPermission()
            if (!DnsController.hasWritePermission(this)) toast(getString(R.string.need_permission_toast))
            DnsSwitchService.start(this, "打开主开关")
            prefs.addLog("打开主开关", "后台监听已启动")
        } else {
            DnsSwitchService.stop(this)
            prefs.addLog("关闭主开关", "后台监听已停止")
        }
    }

    /** Hide or show this app's card in the recents list, effective immediately. */
    private fun applyHideFromRecents(hide: Boolean) {
        try {
            val am = getSystemService(ActivityManager::class.java) ?: return
            am.appTasks.firstOrNull()?.setExcludeFromRecents(hide)
        } catch (e: Exception) {
            // Some OEM ROMs may refuse; never crash over this.
        }
    }

    private fun runOnce() {
        val outcome = DnsController.evaluateAndApply(this, force = true)
        val text = DnsController.describeOutcome(this, outcome)
        prefs.addLog("手动检测", text)
        toast(getString(R.string.run_once_done, text))
        refreshStatus()
    }

    private fun bindCurrentSim() {
        val sub = DnsController.currentDataSubId(this)
        if (sub < 0) {
            toast(getString(R.string.bind_failed))
            return
        }
        prefs.targetSubId = sub
        prefs.addLog("绑定目标卡", "目标卡 ID = $sub")
        toast(getString(R.string.bind_ok, sub))
        refreshTarget()
        if (prefs.masterEnabled) DnsSwitchService.start(this, "绑定目标卡")
    }

    private fun saveDotHost() {
        val input = etDotHost.text?.toString()?.trim().orEmpty()
        if (!DnsController.isValidHostname(input)) {
            tilDotHost.error = getString(R.string.dns_invalid)
            return
        }
        tilDotHost.error = null
        prefs.dotHost = input
        if (PRESET_DNS.none { it.host == input }) prefs.addDotHostHistory(input)
        refreshDnsChoices()
        etDotHost.setText(input, false)
        toast(getString(R.string.dns_saved))
        if (prefs.masterEnabled) DnsSwitchService.start(this, "修改 DoT 域名")
    }

    /** Presets plus saved custom hostnames, shown when the DNS field is tapped. */
    private fun setupDnsDropdown() {
        dnsAdapter = DnsChoiceAdapter(this) { host ->
            prefs.removeDotHostHistory(host)
            refreshDnsChoices()
            toast(getString(R.string.dns_history_deleted))
        }
        etDotHost.setAdapter(dnsAdapter)
        refreshDnsChoices()
        etDotHost.setOnItemClickListener { _, _, position, _ ->
            val choice = dnsAdapter.getItem(position)
            etDotHost.setText(choice.host, false)
            etDotHost.setSelection(choice.host.length)
            saveDotHost()
        }
        etDotHost.setOnClickListener { etDotHost.showDropDown() }
        etDotHost.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) etDotHost.showDropDown()
        }
    }

    private fun refreshDnsChoices() {
        val history = prefs.dotHostHistory()
            .filter { host -> PRESET_DNS.none { it.host == host } }
            .map { host -> DnsChoice(getString(R.string.dns_history_label) + " · " + host, host, true) }
        dnsAdapter.setChoices(PRESET_DNS + history)
    }

    /** Probe the currently selected DNS server; runs off the UI thread. */
    private fun testDns() {
        val input = etDotHost.text?.toString()?.trim().orEmpty()
        val host = if (DnsController.isValidHostname(input)) input else prefs.dotHost
        btnTestDns.isEnabled = false
        tvTestResult.visibility = View.VISIBLE
        tvTestResult.text = getString(R.string.test_running, host)
        Thread {
            val result = DnsTester.test(this, host)
            runOnUiThread {
                btnTestDns.isEnabled = true
                val main = if (result.ok) {
                    getString(R.string.test_ok, result.host, result.latencyMs)
                } else {
                    getString(R.string.test_fail, result.host, result.detail)
                }
                val system = if (result.systemActive) {
                    getString(R.string.test_system_on, result.systemServer ?: getString(R.string.unknown))
                } else {
                    getString(R.string.test_system_off)
                }
                tvTestResult.text = main + "\n" + system
                prefs.addLog("连接测试", main)
            }
        }.start()
    }

    private fun copyAdbCommand() {
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("adb", getString(R.string.adb_command)))
        toast(getString(R.string.copied))
    }

    @SuppressLint("BatteryLife")
    private fun openBatterySettings() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:$packageName"))
        if (!tryStart(direct)) {
            if (!tryStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) openAppDetails()
        }
    }

    private fun openAppDetails() {
        tryStart(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:$packageName"))
        )
    }

    private fun tryStart(intent: Intent): Boolean =
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            false
        }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (e: Exception) {
                // Never crash over the notification permission.
            }
        }
    }

    private fun setSwitchSilently(checked: Boolean) {
        switchMaster.setOnCheckedChangeListener(null)
        switchMaster.isChecked = checked
        switchMaster.setOnCheckedChangeListener(switchListener)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REFRESH_MS = 2000L

        /** Well-known public DoT servers offered in the dropdown. */
        private val PRESET_DNS = listOf(
            DnsChoice("Cloudflare 1.1.1.1", "1dot1dot1dot1.cloudflare-dns.com", false),
            DnsChoice("Google 8.8.8.8", "dns.google", false),
            DnsChoice("Quad9 9.9.9.9", "dns.quad9.net", false),
            DnsChoice("Quad9 9.9.9.10", "dns10.quad9.net", false),
            DnsChoice("AdGuard", "dns.adguard-dns.com", false)
        )
    }
}
