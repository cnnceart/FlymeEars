package io.github.cnnceart.flymeears.host;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Immutable symbol profile for one exactly verified host package version. */
public final class MeizuHostProfile {
    public static final String PACKAGE = "com.meizu.earphone";
    public static final String VERIFIED_VERSION = "100.12.23";

    private final String packageName;
    private final String versionName;
    private final String profileId;
    private final Map<HostSymbol, String> symbols;

    private MeizuHostProfile(String packageName, String versionName, String profileId,
                             Map<HostSymbol, String> symbols) {
        this.packageName = packageName;
        this.versionName = versionName;
        this.profileId = profileId;
        this.symbols = symbols.isEmpty() ? Collections.emptyMap()
                : Collections.unmodifiableMap(new EnumMap<>(symbols));
    }

    /** Returns a profile only for an exactly verified host version. Unknown versions stay empty. */
    public static MeizuHostProfile resolve(String packageName, String versionName) {
        if (PACKAGE.equals(packageName) && VERIFIED_VERSION.equals(versionName)) {
            return current();
        }
        return new MeizuHostProfile(packageName, versionName, "unsupported:" + packageName + "@" + versionName,
                Collections.emptyMap());
    }

    public static MeizuHostProfile current() {
        EnumMap<HostSymbol, String> m = new EnumMap<>(HostSymbol.class);
        m.put(HostSymbol.WRAPPER_CLASS, "com.meizu.earphone.audiodo.mzbluetooth.MzBluetoothWrapper");
        m.put(HostSymbol.DEVICE_CLASS, "com.meizu.earphone.audiodo.model.AudioDevice");
        m.put(HostSymbol.STATUS_CLASS, "com.meizu.earphone.audiodo.model.AudioFunctionStatusModel");
        m.put(HostSymbol.BATTERY_CLASS, "com.meizu.bluetooth.sdk.ElectricityOfDevice");
        m.put(HostSymbol.WEARING_CLASS, "com.meizu.bluetooth.sdk.EarphoneWearingStatus");
        m.put(HostSymbol.STORE_CLASS, "h5.b");
        m.put(HostSymbol.LIST_VM_CLASS, "e6.a");
        m.put(HostSymbol.LIST_ADAPTER_CLASS, "b6.e");
        m.put(HostSymbol.LIST_ACTIVITY_CLASS,
                "com.meizu.earphone.biz.deviceList.activity.DeviceListActivity");
        m.put(HostSymbol.SCAN_ACTIVITY_CLASS,
                "com.meizu.earphone.biz.scan.activity.ScanDeviceListActivity");
        m.put(HostSymbol.SCAN_ITEM_CLASS, "l6.j");
        m.put(HostSymbol.SCAN_EVENT_CLASS, "l6.g");
        m.put(HostSymbol.CFG_ACTIVITY_CLASS,
                "com.meizu.earphone.biz.configuration.activity.CfgActivity");
        m.put(HostSymbol.HIGH_QUALITY_PAGE_CLASS,
                "com.meizu.earphone.biz.configuration.activity.CfgHighQualityActivity");
        m.put(HostSymbol.DUAL_CONNECT_PAGE_CLASS,
                "com.meizu.earphone.biz.configuration.activity.CfgDoubleConnectActivity");
        m.put(HostSymbol.EQ_PAGE_CLASS,
                "com.meizu.earphone.biz.configuration.activity.CfgEQActivity");
        m.put(HostSymbol.POPUP_FRAGMENT_CLASS,
                "com.meizu.bluetooth.sdk.MzfpDeviceConnectedFragment");
        m.put(HostSymbol.POPUP_ACTIVITY_CLASS, "com.meizu.bluetooth.sdk.MzfpDailogActivity");
        m.put(HostSymbol.REMOTE_PREF_SERVICE_CLASS,
                "com.meizu.earphone.biz.devicecontrol.RemotePrefService");
        m.put(HostSymbol.REMOTE_PREF_IMPL_CLASS,
                "com.meizu.earphone.biz.devicecontrol.remote.RemotePrefServiceImpl");
        m.put(HostSymbol.CONNECTION_CALLBACK_INTERFACE_CLASS,
                "com.meizu.earphone.biz.devicecontrol.remote.IBluetoothConnectionStatusCallback");
        m.put(HostSymbol.FEATURE_ENUM_CLASS, "i5.a");
        m.put(HostSymbol.DIALOG_CLICK_LISTENER_CLASS, "o5.c");

        m.put(HostSymbol.WRAPPER_IS_CONNECTED, "isConnected");
        m.put(HostSymbol.WRAPPER_GET_ADDRESS, "getDeviceAddress");
        m.put(HostSymbol.WRAPPER_GET_CACHE_DEVICE, "getCacheDevice");
        m.put(HostSymbol.WRAPPER_READ_STATUS_MODEL, "readStatusModelFromMeizuSDK");
        m.put(HostSymbol.WRAPPER_QUERY_BATTERY, "queryBattery");
        m.put(HostSymbol.WRAPPER_SET_ANC_SWITCH, "setAncSwitch");
        m.put(HostSymbol.WRAPPER_SET_ANC_MODE, "setAncMode");
        m.put(HostSymbol.WRAPPER_SET_EQ_MODE, "setEQMode");
        m.put(HostSymbol.WRAPPER_SET_MULTIPLE_CONNECTION, "setMultipleConnectionEnable");
        m.put(HostSymbol.WRAPPER_SET_LOW_LATENCY, "setLowLatency");
        m.put(HostSymbol.WRAPPER_SET_HIGH_QUALITY, "setHighQualityMode");
        m.put(HostSymbol.WRAPPER_SET_LHDC_AUDIO_MODE, "setLhdcAudioMode");
        m.put(HostSymbol.WRAPPER_SET_LHDC_ENABLE, "setLhdcEnable");
        m.put(HostSymbol.WRAPPER_SET_DEVICE_NAME, "setDeviceName");
        m.put(HostSymbol.WRAPPER_DISCONNECT, "disconnectDevice");
        m.put(HostSymbol.WRAPPER_QUERY_WEARING, "queryWearingStatus");
        m.put(HostSymbol.WRAPPER_ACTIVATE_PERSONAL, "activatePersonalSound");
        m.put(HostSymbol.WRAPPER_DEACTIVATE_PERSONAL, "deactivatePersonalSound");
        m.put(HostSymbol.WRAPPER_HANDLE_CONNECTED_STATE, "handleConnectedStateChanged");
        m.put(HostSymbol.WRAPPER_CONNECT_TO_DEVICE, "connectToDevice");
        m.put(HostSymbol.WRAPPER_SET_EQ_CONFIGS, "setEqConfigs");
        m.put(HostSymbol.WRAPPER_GET_EQ_CONFIGS, "getEqConfigs");

        m.put(HostSymbol.DEVICE_FIELD_ID, "a");
        m.put(HostSymbol.DEVICE_FIELD_NAME, "d");
        m.put(HostSymbol.STATUS_FIELD_BATTERY, "a");
        m.put(HostSymbol.STATUS_FIELD_NAME, "b");
        m.put(HostSymbol.STATUS_FIELD_ANC_SWITCH, "c");
        m.put(HostSymbol.STATUS_FIELD_ANC_LEVEL, "d");
        m.put(HostSymbol.STATUS_FIELD_EQ, "q");
        m.put(HostSymbol.STATUS_FIELD_HIGH_QUALITY, "o");
        m.put(HostSymbol.STATUS_FIELD_LHDC_MODE, "p");
        m.put(HostSymbol.STATUS_FIELD_DUAL_CONNECT, "i");
        m.put(HostSymbol.STATUS_FIELD_DUAL_DEVICES, "j");
        m.put(HostSymbol.STATUS_FIELD_LOW_LATENCY, "r");
        m.put(HostSymbol.STATUS_FIELD_LOW_LATENCY_SUPPORT, "v");
        m.put(HostSymbol.STATUS_FIELD_LHDC_SUPPORT, "s");
        m.put(HostSymbol.STATUS_FIELD_LHDC_SWITCH, "t");
        m.put(HostSymbol.FEATURE_FIELD_EQ, "g");
        m.put(HostSymbol.FEATURE_FIELD_HIGH_QUALITY, "j");
        m.put(HostSymbol.FEATURE_FIELD_LOW_LATENCY, "n");
        m.put(HostSymbol.FEATURE_FIELD_DUAL_CONNECT, "k");
        m.put(HostSymbol.DEVICE_METHOD_MODEL, "n");
        m.put(HostSymbol.DEVICE_METHOD_LIVE_DATA, "m");
        m.put(HostSymbol.LIVE_DATA_NOTIFY, "i");
        m.put(HostSymbol.WRAPPER_FIELD_SDK_CALLBACK, "mMzBluetoothCallback");
        m.put(HostSymbol.WRAPPER_FIELD_CALLBACK_HANDLER, "callbackHandler");
        m.put(HostSymbol.WRAPPER_FIELD_CONTEXT, "context");
        m.put(HostSymbol.STORE_METHOD_DEVICES, "c");
        m.put(HostSymbol.LIST_VM_METHOD_REFRESH, "f");
        m.put(HostSymbol.LIST_ADAPTER_METHOD_BIND, "onBindViewHolder");
        m.put(HostSymbol.DEVICE_FIELD_CONNECTION_STATE, "l");
        m.put(HostSymbol.CAPABILITY_RESOLVER_CLASS, "com.bumptech.glide.f");
        m.put(HostSymbol.CAPABILITY_RESOLVER_METHOD, "h");
        m.put(HostSymbol.WRAPPER_REQUEST_MULTIPLE_CONNECTION_DEVICE,
                "requestMultipleConnectionDevice");

        // Battery row / charging icon widgets in the device detail page (100.12.23).
        m.put(HostSymbol.BATTERY_ROW_CLASS, "t5.a");
        m.put(HostSymbol.BATTERY_ROW_FIELD_BOX, "d");
        m.put(HostSymbol.BATTERY_ROW_FIELD_LEFT, "e");
        m.put(HostSymbol.BATTERY_ROW_FIELD_RIGHT, "f");
        m.put(HostSymbol.BATTERY_CELL_CLASS, "k5.b");
        m.put(HostSymbol.BATTERY_CELL_FIELD_TITLE, "a");
        m.put(HostSymbol.BATTERY_CELL_FIELD_LEVEL, "b");
        m.put(HostSymbol.BATTERY_UNIT_VIEW_CLASS,
                "com.meizu.earphone.widgets.BatteryUnitView");
        m.put(HostSymbol.BATTERY_UNIT_FIELD_CHARGE_ICON, "q");
        m.put(HostSymbol.BATTERY_UNIT_FIELD_BATTERY_VIEW, "r");
        m.put(HostSymbol.BATTERY_UNIT_METHOD_SET_CHARGING, "setCharging");
        m.put(HostSymbol.BATTERY_VIEW_CLASS, "com.meizu.earphone.widgets.BatteryView");
        m.put(HostSymbol.BATTERY_VIEW_METHOD_SET_CHARGING, "setCharging");

        // Page / scan symbols (100.12.23).
        m.put(HostSymbol.PAGE_GET_DEVICE_ID_METHOD, "getDeviceId");
        m.put(HostSymbol.HIGH_QUALITY_PAGE_DEVICE_FIELD, "b");
        m.put(HostSymbol.HIGH_QUALITY_PAGE_APPLY_METHOD, "m");
        m.put(HostSymbol.DUAL_CONNECT_PAGE_DEVICE_FIELD, "b");
        m.put(HostSymbol.SCAN_ACTIVITY_VM_METHOD, "j");
        m.put(HostSymbol.SCAN_VM_LIST_METHOD, "f");
        m.put(HostSymbol.SCAN_VM_EMIT_METHOD, "e");
        m.put(HostSymbol.SCAN_ITEM_FIELD_DEVICE_ID, "b");

        // Device center (RemotePrefService -> bcmCallback -> RemoteCallbackList).
        m.put(HostSymbol.REMOTE_PREF_SERVICE_IMPL_FIELD, "a");
        m.put(HostSymbol.REMOTE_PREF_SERVICE_ON_CREATE, "onCreate");
        m.put(HostSymbol.REMOTE_PREF_SERVICE_ON_DESTROY, "onDestroy");
        m.put(HostSymbol.REMOTE_PREF_IMPL_REGISTER_CALLBACK, "registerCallback");
        m.put(HostSymbol.REMOTE_PREF_IMPL_CALLBACK_FIELD, "bcmCallback");
        m.put(HostSymbol.REMOTE_PREF_CALLBACK_CONNECTION_SUCCESS, "deviceConnectionSuccessful");
        m.put(HostSymbol.REMOTE_PREF_CALLBACK_DISCONNECTED, "deviceDisconnected");
        m.put(HostSymbol.REMOTE_PREF_CALLBACK_NOISE_MODE, "onNoiseControlModeChanged");
        m.put(HostSymbol.REMOTE_PREF_CALLBACK_WEARING, "earphoneWearingStatusChanged");

        // EQ preset/custom curve and visual projection symbols (100.12.23).
        m.put(HostSymbol.WRAPPER_GET_EQ_MODE, "getEQMode");
        m.put(HostSymbol.CFG_ADAPTER_CLASS, "p5.i");
        m.put(HostSymbol.SCAN_ADAPTER_CLASS, "j6.e");
        m.put(HostSymbol.SP_PROVIDER_CLASS, "com.meizu.earphone.biz.devicecontrol.SPProvider");
        m.put(HostSymbol.DIALOG_LISTENER_CASE_FIELD, "a");
        m.put(HostSymbol.DIALOG_LISTENER_OWNER_FIELD, "b");
        m.put(HostSymbol.EQ_PAGE_BINDING_FIELD, "b");
        m.put(HostSymbol.EQ_BINDING_VIEW_FIELD, "b");
        m.put(HostSymbol.HANDLE_CUSTOM_EQ_METHOD, "handleCustomEQBtnClick");
        return new MeizuHostProfile(PACKAGE, VERIFIED_VERSION,
                "com.meizu.earphone@100.12.23", m);
    }

    public String packageName() { return packageName; }
    public String versionName() { return versionName; }
    public String profileId() { return profileId; }
    public boolean supported() { return !symbols.isEmpty(); }

    public String require(HostSymbol symbol) {
        String value = symbols.get(symbol);
        if (value == null || value.isEmpty()) {
            throw new IllegalStateException("host profile " + profileId + " has no " + symbol);
        }
        return value;
    }

    public String get(HostSymbol symbol) {
        return symbols.get(symbol);
    }

    public Map<HostSymbol, String> symbols() {
        return symbols;
    }
}
