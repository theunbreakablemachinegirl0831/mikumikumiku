package kittoku.osc.timer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.content.SharedPreferences
import android.net.VpnService
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import kittoku.osc.R
import kittoku.osc.activity.MainActivity
import kittoku.osc.preference.OscPrefKey
import kittoku.osc.preference.accessor.getBooleanPrefValue
import kittoku.osc.preference.accessor.getStringPrefValue
import kittoku.osc.preference.accessor.setBooleanPrefValue
import kittoku.osc.preference.accessor.setStringPrefValue
import kittoku.osc.preference.checkPreferences
import kittoku.osc.service.ACTION_VPN_CONNECT
import kittoku.osc.service.ACTION_VPN_DISCONNECT
import kittoku.osc.service.LAST_ERROR_KEY
import kittoku.osc.service.SstpVpnService

/**
 * Hidden screen behind the timer. Stores SSTP server settings in the same
 * preferences the Open SSTP Client engine reads, then starts/stops its service.
 * Defaults (vpn / vpn, no certificate check) suit VPN Gate / SoftEther servers.
 */
class SyncActivity : AppCompatActivity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var hostEdit: EditText
    private lateinit var userEdit: EditText
    private lateinit var passEdit: EditText
    private lateinit var verifyCheck: CheckBox
    private lateinit var stateText: TextView
    private lateinit var toggleButton: Button

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == OscPrefKey.ROOT_STATE.name || key == OscPrefKey.HOME_STATUS.name || key == LAST_ERROR_KEY) {
            runOnUiThread { refreshState() }
        }
    }

    private val prepareLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                startEngine(ACTION_VPN_CONNECT)
            } else {
                Toast.makeText(this, "권한이 필요해요", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sync)

        prefs = PreferenceManager.getDefaultSharedPreferences(this)

        hostEdit = findViewById(R.id.hostEdit)
        userEdit = findViewById(R.id.userEdit)
        passEdit = findViewById(R.id.passEdit)
        verifyCheck = findViewById(R.id.verifyCheck)
        stateText = findViewById(R.id.stateText)
        toggleButton = findViewById(R.id.toggleButton)

        val host = getStringPrefValue(OscPrefKey.HOME_HOSTNAME, prefs)
        val port = prefs.getString(OscPrefKey.SSL_PORT.name, null)
        hostEdit.setText(if (host.isNotEmpty() && port != null && port != "443") "$host:$port" else host)
        userEdit.setText(getStringPrefValue(OscPrefKey.HOME_USERNAME, prefs).ifEmpty { "vpn" })
        passEdit.setText(getStringPrefValue(OscPrefKey.HOME_PASSWORD, prefs).ifEmpty { "vpn" })
        verifyCheck.isChecked = prefs.contains(OscPrefKey.SSL_DO_VERIFY.name) &&
            getBooleanPrefValue(OscPrefKey.SSL_DO_VERIFY, prefs)

        toggleButton.setOnClickListener {
            if (isRunning()) {
                startEngine(ACTION_VPN_DISCONNECT)
            } else {
                connect()
            }
        }

        findViewById<Button>(R.id.saveButton).setOnClickListener {
            if (save()) Toast.makeText(this, "저장했어요", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.advancedButton).setOnClickListener {
            save()
            startActivity(Intent(this, MainActivity::class.java))
        }

        findViewById<Button>(R.id.backButton).setOnClickListener { finish() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        prefs.registerOnSharedPreferenceChangeListener(listener)
        refreshState()
    }

    override fun onPause() {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        super.onPause()
    }

    private fun isRunning() = getBooleanPrefValue(OscPrefKey.ROOT_STATE, prefs)

    private fun refreshState() {
        val running = isRunning()
        val status = getStringPrefValue(OscPrefKey.HOME_STATUS, prefs)
        stateText.text = buildString {
            append(if (running) "동기화 켜짐" else "동기화 꺼짐")
            if (status.isNotEmpty()) append("\n").append(status)
            val lastError = prefs.getString(LAST_ERROR_KEY, null)
            if (!running && !lastError.isNullOrEmpty()) append("\n\n마지막 오류\n").append(lastError)
        }
        toggleButton.text = if (running) "동기화 끄기" else "동기화 켜기"
    }

    /** Accepts "host", "host:port" or a pasted URL. */
    private fun save(): Boolean {
        var raw = hostEdit.text.toString().trim()
        raw = raw.removePrefix("https://").removePrefix("http://").substringBefore("/")
        if (raw.isEmpty()) {
            Toast.makeText(this, "서버 주소를 입력해 주세요", Toast.LENGTH_SHORT).show()
            return false
        }

        var host = raw
        var port = "443"
        val colon = raw.lastIndexOf(':')
        if (colon > 0 && raw.indexOf(':') == colon) {
            val p = raw.substring(colon + 1).toIntOrNull()
            if (p == null || p !in 1..65535) {
                Toast.makeText(this, "포트 번호가 이상해요", Toast.LENGTH_SHORT).show()
                return false
            }
            host = raw.substring(0, colon)
            port = p.toString()
        }

        setStringPrefValue(host, OscPrefKey.HOME_HOSTNAME, prefs)
        prefs.edit().putString(OscPrefKey.SSL_PORT.name, port).apply()
        setStringPrefValue(userEdit.text.toString().trim(), OscPrefKey.HOME_USERNAME, prefs)
        setStringPrefValue(passEdit.text.toString(), OscPrefKey.HOME_PASSWORD, prefs)
        setBooleanPrefValue(verifyCheck.isChecked, OscPrefKey.SSL_DO_VERIFY, prefs)
        return true
    }

    private fun connect() {
        if (!save()) return
        prefs.edit().remove(LAST_ERROR_KEY).apply()

        checkPreferences(prefs)?.also {
            Toast.makeText(this, it, Toast.LENGTH_LONG).show()
            return
        }

        val intent = VpnService.prepare(this)
        if (intent != null) {
            prepareLauncher.launch(intent)
        } else {
            startEngine(ACTION_VPN_CONNECT)
        }
    }

    private fun startEngine(action: String) {
        val intent = Intent(this, SstpVpnService::class.java).setAction(action)
        if (action == ACTION_VPN_CONNECT) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }
}
