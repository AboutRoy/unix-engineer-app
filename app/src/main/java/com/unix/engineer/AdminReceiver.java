package com.unix.engineer;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Device Admin / Device Owner receiver for the Unix Engineer kiosk.
 * Once this app is set as Device Owner (via
 *   adb shell dpm set-device-owner com.unix.engineer/.AdminReceiver )
 * it can lock the device into kiosk mode, control SIM/location policy,
 * and whitelist the allowed apps.
 */
public class AdminReceiver extends DeviceAdminReceiver {
    @Override
    public void onEnabled(Context context, Intent intent) {
        super.onEnabled(context, intent);
    }
}
