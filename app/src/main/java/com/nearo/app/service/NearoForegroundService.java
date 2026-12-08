package com.nearo.app.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.nearo.app.AppContainer;
import com.nearo.app.MainActivity;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.domain.discovery.DiscoverySessionManager;
import com.nearo.app.domain.discovery.DiscoverySessionState;
import com.nearo.app.transport.ble.BleCapabilityChecker;
import com.nearo.app.util.NLog;

/**
 * Connected-device foreground service owning active BLE discovery/session lifetime so Android
 * preserves scanning and advertising during a user-started session.
 *
 * <p>Only promotes to {@code FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE} when BLE runtime permissions
 * are granted (Android 14+ requirement, {@code D-014}).
 */
public class NearoForegroundService extends Service {

    private static final String TAG = "NearoFgService";
    private static final String CHANNEL_ID = "nearo_discovery_channel";
    private static final int NOTIFICATION_ID = 2001;
    public static final String ACTION_START_DISCOVERY = "com.nearo.app.action.START_DISCOVERY";
    public static final String ACTION_STOP_DISCOVERY = "com.nearo.app.action.STOP_DISCOVERY";

    public final class LocalBinder extends Binder {
        @NonNull
        public NearoForegroundService getService() {
            return NearoForegroundService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private AppContainer container;
    private boolean receiverRegistered = false;
    private boolean foregroundActive = false;
    private boolean wasDiscovering = false;
    @Nullable private Boolean lastNotifiedDiscoverable = null;

    private final DiscoverySessionManager.StateObserver discoveryObserver = state ->
            mainHandler.post(() -> {
                if (!foregroundActive) {
                    return;
                }
                boolean discovering = state.getStatus() == DiscoverySessionState.Status.DISCOVERING;
                if (discovering) {
                    wasDiscovering = true;
                    if (lastNotifiedDiscoverable == null
                            || lastNotifiedDiscoverable != state.isDiscoverable()) {
                        lastNotifiedDiscoverable = state.isDiscoverable();
                        updateNotification(state.isDiscoverable());
                    }
                } else if (wasDiscovering) {
                    wasDiscovering = false;
                    lastNotifiedDiscoverable = null;
                    demoteAndStop();
                }
            });

    private final BroadcastReceiver bluetoothStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !BleCapabilityChecker.ACTION_BLUETOOTH_STATE_CHANGED.equals(
                    intent.getAction())) {
                return;
            }
            boolean enabled = BleCapabilityChecker.isBluetoothEnabledBroadcast(intent);
            if (!enabled) {
                container.getBleTransport().onBluetoothPowerChanged(false);
                container.getDiscoveryManager().updateEnvironment(
                        false, DiscoverySessionState.Status.BLUETOOTH_DISABLED);
                demoteAndStop();
            } else {
                BleCapabilityChecker.Status status = BleCapabilityChecker.check(context);
                boolean advSupported = status != BleCapabilityChecker.Status.ADVERTISING_UNSUPPORTED
                        && status != BleCapabilityChecker.Status.BLE_UNSUPPORTED;
                container.getDiscoveryManager().updateEnvironment(advSupported, null);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        container = ((NearoApp) getApplication()).getContainer();
        createNotificationChannel();
        ContextCompat.registerReceiver(
                this,
                bluetoothStateReceiver,
                new IntentFilter(BleCapabilityChecker.ACTION_BLUETOOTH_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED);
        receiverRegistered = true;
        container.getDiscoveryManager().addObserver(discoveryObserver);
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP_DISCOVERY.equals(action)) {
            container.getDiscoveryManager().stopSession();
            demoteAndStop();
            return START_NOT_STICKY;
        }

        if (!BleCapabilityChecker.hasBlePermissions(this)) {
            NLog.w(TAG, "Cannot promote foreground service without BLE permissions");
            container.getDiscoveryManager().updateEnvironment(
                    false, DiscoverySessionState.Status.PERMISSION_DENIED);
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        boolean discoverable = container.getSettingsStore().isDiscoverable();
        if (!promoteForeground(discoverable)) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        lastNotifiedDiscoverable = discoverable;

        if (ACTION_START_DISCOVERY.equals(action)) {
            wasDiscovering = false;
            container.getDiscoveryManager().startSession();
        }
        return START_NOT_STICKY;
    }

    public void updateNotification(boolean discoverable) {
        if (!foregroundActive) {
            return;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(discoverable));
        }
    }

    public void demoteAndStop() {
        if (foregroundActive) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foregroundActive = false;
        }
        stopSelf();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        container.getDiscoveryManager().removeObserver(discoveryObserver);
        mainHandler.removeCallbacksAndMessages(null);
        if (receiverRegistered) {
            unregisterReceiver(bluetoothStateReceiver);
            receiverRegistered = false;
        }
        container.getDiscoveryManager().stopSession();
        container.getBleTransport().closeAllGatt();
        foregroundActive = false;
        wasDiscovering = false;
        lastNotifiedDiscoverable = null;
        super.onDestroy();
    }

    private boolean promoteForeground(boolean discoverable) {
        try {
            Notification notification = buildNotification(discoverable);
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            foregroundActive = true;
            return true;
        } catch (SecurityException ex) {
            NLog.w(TAG, "SecurityException starting connectedDevice foreground service");
            container.getDiscoveryManager().updateEnvironment(
                    false, DiscoverySessionState.Status.PERMISSION_DENIED);
            return false;
        }
    }

    private void createNotificationChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.discovery_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.discovery_notification_channel_desc));
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    @NonNull
    private Notification buildNotification(boolean discoverable) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, NearoForegroundService.class);
        stopIntent.setAction(ACTION_STOP_DISCOVERY);
        PendingIntent stopPending = PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String text = getString(discoverable
                ? R.string.discovery_notification_discoverable
                : R.string.discovery_notification_scanning);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_near_me)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPending)
                .addAction(0, getString(R.string.action_stop_discovery), stopPending)
                .build();
    }

    public static void startDiscovery(@NonNull Context context) {
        Intent intent = new Intent(context.getApplicationContext(), NearoForegroundService.class);
        intent.setAction(ACTION_START_DISCOVERY);
        ContextCompat.startForegroundService(context.getApplicationContext(), intent);
    }

    public static void stopDiscovery(@NonNull Context context) {
        Intent intent = new Intent(context.getApplicationContext(), NearoForegroundService.class);
        intent.setAction(ACTION_STOP_DISCOVERY);
        context.getApplicationContext().startService(intent);
    }
}
