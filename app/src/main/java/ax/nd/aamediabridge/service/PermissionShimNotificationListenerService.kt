package ax.nd.aamediabridge.service

import android.service.notification.NotificationListenerService

class PermissionShimNotificationListenerService : NotificationListenerService() {
    // intentionally empty — exists only to grant getActiveSessions access
}
