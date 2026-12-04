package app.versenlab.thewall.phone;

import android.app.admin.DeviceAdminReceiver;

/**
 * Device admin, not device owner: no policies at all. Its one effect is that
 * Android refuses to uninstall the app while it's active.
 */
public class AdminReceiver extends DeviceAdminReceiver {
}
