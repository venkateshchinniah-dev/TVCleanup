package com.gathin.tvhome;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.input.InputManager;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.Set;

public class DeviceStatusHelper {

    private final Context context;
    private final View rootTile;
    private final ImageView wifiIcon;
    private final TextView wifiText;
    private final ImageView btIcon;
    private final TextView btText;
    private final ImageView audioIcon;
    private final TextView audioText;

    private static final int COLOR_CONNECTED = 0xFF30D158;
    private static final int COLOR_DISCONNECTED = 0xE6FFFFFF;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean listening = false;

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            updateStatus();
            if (listening) {
                handler.postDelayed(this, 10_000L);
            }
        }
    };

    private AudioDeviceCallback audioCallback;
    private BroadcastReceiver btReceiver;

    public DeviceStatusHelper(Context context, View rootTile) {
        this.context = context;
        this.rootTile = rootTile;
        if (rootTile != null) {
            this.wifiIcon = rootTile.findViewById(R.id.statusWifiIcon);
            this.wifiText = rootTile.findViewById(R.id.statusWifiText);
            this.btIcon = rootTile.findViewById(R.id.statusBtIcon);
            this.btText = rootTile.findViewById(R.id.statusBtText);
            this.audioIcon = rootTile.findViewById(R.id.statusAudioIcon);
            this.audioText = rootTile.findViewById(R.id.statusAudioText);
        } else {
            this.wifiIcon = null;
            this.wifiText = null;
            this.btIcon = null;
            this.btText = null;
            this.audioIcon = null;
            this.audioText = null;
        }
    }

    public void onResume() {
        if (rootTile == null) return;
        listening = true;
        updateStatus();
        handler.removeCallbacks(refreshRunnable);
        handler.postDelayed(refreshRunnable, 10_000L);

        // Register Audio Device Callback (API 23+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && audioCallback == null) {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                audioCallback = new AudioDeviceCallback() {
                    @Override
                    public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                        updateStatus();
                    }

                    @Override
                    public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                        updateStatus();
                    }
                };
                am.registerAudioDeviceCallback(audioCallback, handler);
            }
        }

        // Register Bluetooth Broadcast Receiver
        if (btReceiver == null) {
            btReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    updateStatus();
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
            filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
            filter.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            filter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
            filter.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
            filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
            try {
                context.registerReceiver(btReceiver, filter);
            } catch (Exception ignored) {
            }
        }
    }

    public void onPause() {
        listening = false;
        handler.removeCallbacks(refreshRunnable);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && audioCallback != null) {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.unregisterAudioDeviceCallback(audioCallback);
            }
            audioCallback = null;
        }

        if (btReceiver != null) {
            try {
                context.unregisterReceiver(btReceiver);
            } catch (Exception ignored) {
            }
            btReceiver = null;
        }
    }

    public void updateStatus() {
        if (rootTile == null) return;

        AudioDeviceInfo[] outputs = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            }
        }

        // 1. Wi-Fi Status
        updateWifiStatus();

        // 2. Bluetooth Status
        updateBluetoothStatus(outputs);

        // 3. Audio Output Status
        updateAudioStatus(outputs);
    }

    private void setWifiColor(boolean connected) {
        int color = connected ? COLOR_CONNECTED : COLOR_DISCONNECTED;
        if (wifiText != null) {
            wifiText.setTextColor(color);
        }
        if (wifiIcon != null) {
            if (connected) {
                wifiIcon.setColorFilter(COLOR_CONNECTED);
            } else {
                wifiIcon.clearColorFilter();
            }
        }
    }

    private void setBtColor(boolean connected) {
        int color = connected ? COLOR_CONNECTED : COLOR_DISCONNECTED;
        if (btText != null) {
            btText.setTextColor(color);
        }
        if (btIcon != null) {
            if (connected) {
                btIcon.setColorFilter(COLOR_CONNECTED);
            } else {
                btIcon.clearColorFilter();
            }
        }
    }

    private void updateWifiStatus() {
        if (wifiText == null) return;
        boolean connected = false;
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            boolean wifi = false, ethernet = false, online = false;
            if (cm != null) {
                for (Network net : cm.getAllNetworks()) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                    if (caps == null) continue;
                    if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                    online = true;
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) ethernet = true;
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true;
                }
            }
            if (!online) {
                wifiText.setText("Offline");
                if (wifiIcon != null) wifiIcon.setImageResource(R.drawable.ic_wifi);
                connected = false;
            } else if (ethernet) {
                wifiText.setText("Ethernet");
                if (wifiIcon != null) wifiIcon.setImageResource(R.drawable.ic_ethernet);
                connected = true;
            } else if (wifi) {
                WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
                String ssid = info != null ? info.getSSID() : null;
                if (ssid != null) {
                    ssid = ssid.replace("\"", "").trim();
                    if (!ssid.isEmpty() && !ssid.contains("unknown") && !ssid.equals("0x")) {
                        wifiText.setText(ssid);
                    } else {
                        wifiText.setText("Wi-Fi");
                    }
                } else {
                    wifiText.setText("Wi-Fi");
                }
                if (wifiIcon != null) wifiIcon.setImageResource(R.drawable.ic_wifi);
                connected = true;
            } else {
                wifiText.setText("Connected");
                if (wifiIcon != null) wifiIcon.setImageResource(R.drawable.ic_wifi);
                connected = true;
            }
        } catch (Exception e) {
            wifiText.setText("Wi-Fi");
            connected = false;
        }
        setWifiColor(connected);
    }

    private void updateBluetoothStatus(AudioDeviceInfo[] outputs) {
        if (btText == null) return;
        try {
            // Check global settings for Bluetooth power state first (works without special permissions)
            int btSetting = 1;
            try {
                btSetting = android.provider.Settings.Global.getInt(context.getContentResolver(), "bluetooth_on", 1);
            } catch (Exception ignored) {
            }
            if (btSetting == 0) {
                btText.setText("Bluetooth: Off");
                setBtColor(false);
                return;
            }

            BluetoothAdapter adapter = null;
            try {
                adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter != null && !adapter.isEnabled()) {
                    btText.setText("Bluetooth: Off");
                    setBtColor(false);
                    return;
                }
            } catch (SecurityException ignored) {
                // Runtime permission not granted on API 31+, proceed with AudioManager and InputManager
            }

            // 1. Check if audio device is currently routed via Bluetooth
            if (outputs != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                for (AudioDeviceInfo dev : outputs) {
                    int type = dev.getType();
                    if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        type == AudioDeviceInfo.TYPE_HEARING_AID) {
                        CharSequence pName = dev.getProductName();
                        String name = (pName != null && pName.length() > 0) ? pName.toString() : "BT Speaker";
                        btText.setText("BT: " + name);
                        setBtColor(true);
                        return;
                    }
                }
            }

            // 2. Check InputManager for Bluetooth Remote or Gamepad
            InputManager im = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
            if (im != null) {
                for (int id : im.getInputDeviceIds()) {
                    InputDevice dev = im.getInputDevice(id);
                    if (dev != null && !dev.isVirtual()) {
                        String name = dev.getName();
                        if (name != null) {
                            String lower = name.toLowerCase();
                            if (lower.contains("btrcu") || lower.contains("remote") || lower.contains("xiaomi") || lower.contains("rcu")) {
                                btText.setText("BT: Mi Remote");
                                setBtColor(true);
                                return;
                            } else if (lower.contains("gamepad") || lower.contains("controller")) {
                                btText.setText("BT: Gamepad");
                                setBtColor(true);
                                return;
                            } else if (lower.contains("keyboard") || lower.contains("mouse")) {
                                btText.setText("BT: " + name);
                                setBtColor(true);
                                return;
                            }
                        }
                    }
                }
            }

            // 3. Check bonded devices for user-friendly name if permitted
            if (adapter != null) {
                try {
                    Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                    if (bonded != null && !bonded.isEmpty()) {
                        for (BluetoothDevice dev : bonded) {
                            try {
                                java.lang.reflect.Method m = dev.getClass().getMethod("isConnected");
                                boolean isConn = (boolean) m.invoke(dev);
                                if (isConn) {
                                    String name = dev.getName();
                                    if (name != null && !name.isEmpty() && !name.toLowerCase().contains("btrcu")) {
                                        btText.setText("BT: " + name);
                                    } else {
                                        btText.setText("BT: Mi Remote");
                                    }
                                    setBtColor(true);
                                    return;
                                }
                            } catch (Exception ignored) {
                            }
                        }
                    }
                } catch (SecurityException ignored) {
                }
            }

            // 4. Check if adapter reports any profile connected
            if (adapter != null) {
                try {
                    java.lang.reflect.Method m = adapter.getClass().getMethod("getConnectionState");
                    int state = (int) m.invoke(adapter);
                    if (state == BluetoothAdapter.STATE_CONNECTED) {
                        btText.setText("BT: Connected");
                        setBtColor(true);
                        return;
                    }
                } catch (Exception ignored) {
                }
            }

            btText.setText("BT: Active");
            setBtColor(true);
        } catch (Exception e) {
            btText.setText("BT: Active");
            setBtColor(true);
        }
    }

    private void updateAudioStatus(AudioDeviceInfo[] devices) {
        if (audioText == null) return;
        try {
            if (devices != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AudioDeviceInfo btDev = null;
                AudioDeviceInfo hdmiDev = null;
                AudioDeviceInfo speakerDev = null;

                for (AudioDeviceInfo dev : devices) {
                    int type = dev.getType();
                    if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        type == AudioDeviceInfo.TYPE_HEARING_AID) {
                        btDev = dev;
                        break;
                    } else if (type == AudioDeviceInfo.TYPE_HDMI ||
                               type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                               type == AudioDeviceInfo.TYPE_HDMI_EARC) {
                        hdmiDev = dev;
                    } else if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                        speakerDev = dev;
                    }
                }

                if (btDev != null) {
                    CharSequence pName = btDev.getProductName();
                    String name = (pName != null && pName.length() > 0) ? pName.toString() : "BT Speaker";
                    audioText.setText("Audio: " + name);
                    if (audioIcon != null) audioIcon.setImageResource(R.drawable.ic_headphones);
                    return;
                }

                if (hdmiDev != null) {
                    CharSequence pName = hdmiDev.getProductName();
                    String name = (pName != null && pName.length() > 0 && !pName.toString().equalsIgnoreCase("HDMI"))
                            ? pName.toString() : "Soundbar (ARC)";
                    audioText.setText("Audio: " + name);
                    if (audioIcon != null) audioIcon.setImageResource(R.drawable.ic_speaker);
                    return;
                }

                if (speakerDev != null) {
                    audioText.setText("Audio: TV Speaker");
                    if (audioIcon != null) audioIcon.setImageResource(R.drawable.ic_speaker);
                    return;
                }
            }
        } catch (Exception e) {
        }
        audioText.setText("Audio: TV Speaker");
        if (audioIcon != null) audioIcon.setImageResource(R.drawable.ic_speaker);
    }
}
