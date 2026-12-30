package com.nearo.app.transport.lan;

import android.content.Context;
import android.net.nsd.DiscoveryRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.util.Hex;
import com.nearo.app.util.NLog;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * Connected-edition-only mDNS/DNS-SD discovery helper (ADR-0011 Stage A).
 *
 * <p>Privacy &amp; permission rules:
 * <ul>
 *   <li>Advertises ONLY protocol version ({@code v=1}) and an 8-byte rotating hex ephemeral ID
 *       ({@code id=...}) — never permanent X25519 keys, display names, or trust claims.</li>
 *   <li>On Android 17 / API 37+, prefers {@link DiscoveryRequest#FLAG_SHOW_PICKER} so the system
 *       grants per-service access without requiring the broad {@code ACCESS_LOCAL_NETWORK}
 *       permission.</li>
 *   <li>Discovery records are strictly untrusted hints handed to {@link LanTransport}; all
 *       connections still authenticate via Noise {@code XX} and mutual consent.</li>
 * </ul>
 */
public final class LanDiscoveryHelper {

    private static final String TAG = "LanDiscovery";
    public static final String SERVICE_TYPE = "_nearo._tcp.";
    public static final String TXT_VERSION = "v";
    public static final String TXT_EPHEMERAL_ID = "id";

    private final NsdManager nsdManager;
    private final LanTransport lanTransport;
    private final Executor callbackExecutor;

    @Nullable private NsdManager.RegistrationListener registrationListener;
    @Nullable private NsdManager.DiscoveryListener discoveryListener;

    public LanDiscoveryHelper(
            @NonNull Context context,
            @NonNull LanTransport lanTransport,
            @NonNull Executor callbackExecutor) {
        this.nsdManager = (NsdManager) context.getApplicationContext()
                .getSystemService(Context.NSD_SERVICE);
        this.lanTransport = Objects.requireNonNull(lanTransport);
        this.callbackExecutor = Objects.requireNonNull(callbackExecutor);
    }

    public boolean isAvailable() {
        return nsdManager != null;
    }

    public void advertise(int port, @NonNull byte[] ephemeralId) {
        if (nsdManager == null || port <= 0 || ephemeralId.length != ProtocolConstants.EPHEMERAL_ID_BYTES) {
            return;
        }
        stopAdvertising();
        String ephHex = Hex.encode(ephemeralId);
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName("nearo-" + ephHex.substring(0, 8));
        info.setServiceType(SERVICE_TYPE);
        info.setPort(port);
        info.setAttribute(TXT_VERSION, String.valueOf(ProtocolConstants.PROTOCOL_VERSION & 0xFF));
        info.setAttribute(TXT_EPHEMERAL_ID, ephHex);

        NsdManager.RegistrationListener listener = new NsdManager.RegistrationListener() {
            @Override
            public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
                NLog.w(TAG, "mDNS registration failed: code=" + errorCode);
            }

            @Override
            public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
                NLog.w(TAG, "mDNS unregistration failed: code=" + errorCode);
            }

            @Override
            public void onServiceRegistered(NsdServiceInfo serviceInfo) {
                NLog.d(TAG, "mDNS service registered");
            }

            @Override
            public void onServiceUnregistered(NsdServiceInfo serviceInfo) {
                NLog.d(TAG, "mDNS service unregistered");
            }
        };
        this.registrationListener = listener;
        try {
            nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (IllegalArgumentException | SecurityException e) {
            this.registrationListener = null;
            NLog.w(TAG, "mDNS registerService error: " + e.getClass().getSimpleName());
        }
    }

    public void startDiscovery() {
        if (nsdManager == null) {
            return;
        }
        stopDiscovery();
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                NLog.w(TAG, "mDNS discovery start failed: code=" + errorCode);
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
                NLog.w(TAG, "mDNS discovery stop failed: code=" + errorCode);
            }

            @Override
            public void onDiscoveryStarted(String serviceType) {
                NLog.d(TAG, "mDNS discovery started");
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
                NLog.d(TAG, "mDNS discovery stopped");
            }

            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                resolveService(serviceInfo);
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
                NLog.d(TAG, "mDNS service lost");
            }
        };
        this.discoveryListener = listener;
        try {
            if (Build.VERSION.SDK_INT >= 37) {
                // Prefer the API 37 system service picker to avoid broad ACCESS_LOCAL_NETWORK.
                DiscoveryRequest request = new DiscoveryRequest.Builder(SERVICE_TYPE)
                        .setFlags(DiscoveryRequest.FLAG_SHOW_PICKER)
                        .build();
                nsdManager.discoverServices(request, callbackExecutor, listener);
            } else {
                nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener);
            }
        } catch (IllegalArgumentException | SecurityException e) {
            this.discoveryListener = null;
            NLog.w(TAG, "mDNS discoverServices error: " + e.getClass().getSimpleName());
        }
    }

    public void stopAdvertising() {
        NsdManager.RegistrationListener listener = this.registrationListener;
        this.registrationListener = null;
        if (nsdManager != null && listener != null) {
            try {
                nsdManager.unregisterService(listener);
            } catch (IllegalArgumentException | SecurityException ignored) {
            }
        }
    }

    public void stopDiscovery() {
        NsdManager.DiscoveryListener listener = this.discoveryListener;
        this.discoveryListener = null;
        if (nsdManager != null && listener != null) {
            try {
                nsdManager.stopServiceDiscovery(listener);
            } catch (IllegalArgumentException | SecurityException ignored) {
            }
        }
    }

    private void resolveService(@NonNull NsdServiceInfo serviceInfo) {
        if (nsdManager == null) {
            return;
        }
        NsdManager.ResolveListener resolveListener = new NsdManager.ResolveListener() {
            @Override
            public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                NLog.w(TAG, "mDNS resolve failed: code=" + errorCode);
            }

            @Override
            public void onServiceResolved(NsdServiceInfo info) {
                onResolved(info);
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                nsdManager.resolveService(serviceInfo, callbackExecutor, resolveListener);
            } else {
                resolveServiceLegacy(nsdManager, serviceInfo, resolveListener);
            }
        } catch (IllegalArgumentException | SecurityException e) {
            NLog.w(TAG, "mDNS resolveService error: " + e.getClass().getSimpleName());
        }
    }

    @SuppressWarnings("deprecation")
    private static void resolveServiceLegacy(
            @NonNull NsdManager manager,
            @NonNull NsdServiceInfo info,
            @NonNull NsdManager.ResolveListener listener) {
        manager.resolveService(info, listener);
    }

    private void onResolved(@NonNull NsdServiceInfo info) {
        Map<String, byte[]> attrs = info.getAttributes();
        if (attrs == null) {
            return;
        }
        byte[] verBytes = attrs.get(TXT_VERSION);
        byte[] idBytes = attrs.get(TXT_EPHEMERAL_ID);
        if (verBytes == null || idBytes == null) {
            return;
        }
        String verStr = new String(verBytes, StandardCharsets.US_ASCII);
        if (!String.valueOf(ProtocolConstants.PROTOCOL_VERSION & 0xFF).equals(verStr)) {
            return;
        }
        String idHex = new String(idBytes, StandardCharsets.US_ASCII);
        byte[] eph = Hex.decodeOrNull(idHex);
        if (eph == null || eph.length != ProtocolConstants.EPHEMERAL_ID_BYTES) {
            return;
        }
        InetAddress host = resolvePrimaryHost(info);
        if (host == null) {
            return;
        }
        int port = info.getPort();
        lanTransport.registerDiscoveredPeer(new PeerHandle("lan-" + idHex), host, port, eph);
    }

    @Nullable
    private static InetAddress resolvePrimaryHost(@NonNull NsdServiceInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (!info.getHostAddresses().isEmpty()) {
                return info.getHostAddresses().get(0);
            }
            return null;
        }
        return getLegacyHost(info);
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private static InetAddress getLegacyHost(@NonNull NsdServiceInfo info) {
        return info.getHost();
    }
}
