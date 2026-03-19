package ax.nd.aamediabridge

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ax.nd.aamediabridge.config.BridgeConfigRepository
import ax.nd.aamediabridge.config.BridgeMode
import ax.nd.aamediabridge.registry.BridgedSession
import ax.nd.aamediabridge.service.BridgeMediaBrowserService
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    data class AppInfo(
        val label: String,
        val packageName: String,
        val checked: Boolean
    )

    inner class AppAdapter(
        private var items: List<AppInfo>,
        private val onCheckedChanged: (String, Boolean) -> Unit
    ) : RecyclerView.Adapter<AppAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val cbApp: CheckBox = view.findViewById(R.id.cbApp)
            val tvAppName: TextView = view.findViewById(R.id.tvAppName)
            val tvPackageName: TextView = view.findViewById(R.id.tvPackageName)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_app, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.tvAppName.text = item.label
            holder.tvPackageName.text = item.packageName
            holder.cbApp.setOnCheckedChangeListener(null)
            holder.cbApp.isChecked = item.checked
            holder.cbApp.setOnCheckedChangeListener { _, isChecked ->
                onCheckedChanged(item.packageName, isChecked)
            }
        }

        override fun getItemCount() = items.size

        fun updateItems(newItems: List<AppInfo>) {
            items = newItems
            notifyDataSetChanged()
        }
    }

    inner class SessionAdapter(
        private var items: List<BridgedSession>
    ) : RecyclerView.Adapter<SessionAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val ivIcon: ImageView = view.findViewById(R.id.ivIcon)
            val tvTitle: TextView = view.findViewById(R.id.tvTitle)
            val tvPackage: TextView = view.findViewById(R.id.tvPackage)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_session, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val session = items[position]
            holder.tvPackage.text = session.packageName

            // Try to get title from metadata
            val metadata = session.controller.metadata
            val title = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
                ?: metadata?.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            holder.tvTitle.text = title ?: session.packageName

            // Load app icon
            try {
                val icon = packageManager.getApplicationIcon(session.packageName)
                holder.ivIcon.setImageDrawable(icon)
            } catch (e: PackageManager.NameNotFoundException) {
                holder.ivIcon.setImageDrawable(null)
            }
        }

        override fun getItemCount() = items.size

        fun updateItems(newItems: List<BridgedSession>) {
            items = newItems
            notifyDataSetChanged()
        }
    }

    private lateinit var configRepo: BridgeConfigRepository
    private lateinit var appAdapter: AppAdapter
    private lateinit var sessionAdapter: SessionAdapter

    private lateinit var cardPermission: MaterialCardView
    private lateinit var tvPermissionStatus: TextView
    private lateinit var btnGrantAccess: Button
    private lateinit var rgMode: RadioGroup
    private lateinit var cardAllowlist: MaterialCardView
    private lateinit var rvAppList: RecyclerView
    private lateinit var rvActiveSessions: RecyclerView

    private var currentAllowlist: Set<String> = emptySet()
    private var allApps: List<AppInfo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        configRepo = BridgeConfigRepository(this)

        cardPermission = findViewById(R.id.cardPermission)
        tvPermissionStatus = findViewById(R.id.tvPermissionStatus)
        btnGrantAccess = findViewById(R.id.btnGrantAccess)
        rgMode = findViewById(R.id.rgMode)
        cardAllowlist = findViewById(R.id.cardAllowlist)
        rvAppList = findViewById(R.id.rvAppList)
        rvActiveSessions = findViewById(R.id.rvActiveSessions)

        // App list adapter
        appAdapter = AppAdapter(emptyList()) { packageName, checked ->
            val newAllowlist = if (checked) {
                currentAllowlist + packageName
            } else {
                currentAllowlist - packageName
            }
            lifecycleScope.launch {
                configRepo.setManualAllowlist(newAllowlist)
            }
        }
        rvAppList.layoutManager = LinearLayoutManager(this)
        rvAppList.adapter = appAdapter

        // Session adapter
        sessionAdapter = SessionAdapter(emptyList())
        rvActiveSessions.layoutManager = LinearLayoutManager(this)
        rvActiveSessions.adapter = sessionAdapter

        // Mode toggle
        rgMode.setOnCheckedChangeListener { _, checkedId ->
            val mode = if (checkedId == R.id.rbManual) BridgeMode.MANUAL else BridgeMode.AUTO
            lifecycleScope.launch {
                configRepo.setMode(mode)
            }
            cardAllowlist.visibility = if (mode == BridgeMode.MANUAL) View.VISIBLE else View.GONE
        }

        // Grant access button
        btnGrantAccess.setOnClickListener {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }

        // Observe config
        lifecycleScope.launch {
            configRepo.configFlow.collectLatest { config ->
                currentAllowlist = config.manualAllowlist

                // Sync radio group without triggering listener
                rgMode.setOnCheckedChangeListener(null)
                rgMode.check(if (config.mode == BridgeMode.MANUAL) R.id.rbManual else R.id.rbAuto)
                rgMode.setOnCheckedChangeListener { _, checkedId ->
                    val mode = if (checkedId == R.id.rbManual) BridgeMode.MANUAL else BridgeMode.AUTO
                    lifecycleScope.launch { configRepo.setMode(mode) }
                    cardAllowlist.visibility = if (mode == BridgeMode.MANUAL) View.VISIBLE else View.GONE
                }

                cardAllowlist.visibility =
                    if (config.mode == BridgeMode.MANUAL) View.VISIBLE else View.GONE

                // Refresh app list with updated check states
                if (allApps.isNotEmpty()) {
                    val updated = allApps.map { it.copy(checked = it.packageName in currentAllowlist) }
                    appAdapter.updateItems(updated)
                }
            }
        }

        // Observe active sessions
        lifecycleScope.launch {
            BridgeMediaBrowserService.activeSessions.collectLatest { sessions ->
                sessionAdapter.updateItems(sessions)
            }
        }

        // Load installed apps
        lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) {
                loadInstalledApps()
            }
            allApps = apps
            appAdapter.updateItems(apps)
        }

        // Start the bridge service
        BridgeMediaBrowserService.start(this)
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUI()
    }

    private fun updatePermissionUI() {
        if (isNotificationListenerEnabled()) {
            tvPermissionStatus.text = getString(R.string.notification_access_granted)
            btnGrantAccess.visibility = View.GONE
        } else {
            tvPermissionStatus.text = getString(R.string.notification_access_required)
            btnGrantAccess.visibility = View.VISIBLE
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val nlsComponent = ComponentName(
            this,
            ax.nd.aamediabridge.service.PermissionShimNotificationListenerService::class.java
        ).flattenToString()
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return enabledListeners.split(":").any { it == nlsComponent }
    }

    private fun loadInstalledApps(): List<AppInfo> {
        val pm = packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        return apps
            .filter { appInfo ->
                // Filter to user-installed or updated system apps
                (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                        (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            }
            .filter { it.packageName != packageName }
            .map { appInfo ->
                AppInfo(
                    label = pm.getApplicationLabel(appInfo).toString(),
                    packageName = appInfo.packageName,
                    checked = appInfo.packageName in currentAllowlist
                )
            }
            .sortedBy { it.label.lowercase() }
    }
}
