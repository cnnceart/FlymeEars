package io.github.cnnceart.flymeears.oppo;

import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.CapabilitySet;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.EarphoneAdapter;
import io.github.cnnceart.flymeears.core.EarphoneSession;
import io.github.cnnceart.flymeears.core.SessionContext;
import io.github.cnnceart.flymeears.core.SystemFacts;
import io.github.cnnceart.flymeears.core.TransportSpec;
import io.github.cnnceart.flymeears.protocol.OppoWireConfig;

/** OPPO Enco（0xAA / RFCOMM）适配器。只依赖 :core 与本模块的 protocol 包。 */
public final class OppoEncoAdapter implements EarphoneAdapter {
    public static final String ID = "oppo-enco";
    public static final String OPPO_RFCOMM_UUID = "0000079a-d102-11e1-9b23-00025b00a5a5";
    public static final int[] FALLBACK_CHANNELS = {15, 1, 2, 3, 4};

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean matches(DeviceIdentity identity, SystemFacts systemFacts) {
        if (identity == null) {
            return false;
        }
        String adapterId = identity.adapterId();
        if (adapterId != null && !ID.equals(adapterId)) {
            return false;
        }
        if (ID.equals(adapterId)) {
            return true;
        }
        if (OppoWireConfig.matchesName(identity.bluetoothName())) {
            return true;
        }
        if (systemFacts != null) {
            if (OppoWireConfig.matchesName(systemFacts.name())) {
                return true;
            }
            for (String uuid : systemFacts.serviceUuids()) {
                if (isOppoServiceUuid(uuid)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isOppoServiceUuid(String uuid) {
        return uuid != null && OPPO_RFCOMM_UUID.equalsIgnoreCase(uuid.trim());
    }

    @Override
    public TransportSpec transportSpec(DeviceIdentity identity, SystemFacts systemFacts) {
        return TransportSpec.rfcomm(OPPO_RFCOMM_UUID, FALLBACK_CHANNELS);
    }

    @Override
    public CapabilitySet capabilities(DeviceIdentity identity, SystemFacts systemFacts,
                                      DeviceSnapshot knownState) {
        return profileFor(identity, systemFacts, knownState).capabilities();
    }

    @Override
    public EarphoneSession open(DeviceIdentity identity, SessionContext context) {
        return new OppoEncoSession(context, profileFor(identity, null, null));
    }

    /** 型号/profile 选择：蓝牙名称优先；名称未识别时允许采用已知快照里的 MODEL。 */
    OppoDeviceProfile profileFor(DeviceIdentity identity, SystemFacts systemFacts,
                                 DeviceSnapshot knownState) {
        String name = identity == null ? null : identity.bluetoothName();
        if (name == null && systemFacts != null) {
            name = systemFacts.name();
        }
        OppoDeviceProfile profile = OppoDeviceProfile.forName(name);
        if (profile == OppoDeviceProfile.ENCO_GENERIC && knownState != null) {
            String model = knownState.value(Attribute.MODEL, String.class);
            if (model != null) {
                OppoDeviceProfile identified = OppoDeviceProfile.forName(model);
                if (identified != OppoDeviceProfile.ENCO_GENERIC) {
                    profile = identified;
                }
            }
        }
        return profile;
    }
}
