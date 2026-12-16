package com.miac.tcl.gateway;

import com.inductiveautomation.ignition.common.BundleUtil;
import com.inductiveautomation.ignition.gateway.model.GatewayContext;
import com.inductiveautomation.ignition.gateway.opcua.server.api.AbstractDeviceModuleHook;
import com.inductiveautomation.ignition.gateway.opcua.server.api.DeviceExtensionPoint;
import com.miac.tcl.core.SharedAccounts;
import java.util.List;

public final class ModuleHook extends AbstractDeviceModuleHook {
    private final SharedAccounts accounts = new SharedAccounts();
    @Override public void setup(GatewayContext context) {
        BundleUtil.get().addBundle(TclDevice.class);
        super.setup(context);
    }
    @Override public void shutdown() {
        try { super.shutdown(); }
        finally { accounts.close(); BundleUtil.get().removeBundle(TclDevice.class); }
    }
    @Override protected List<DeviceExtensionPoint<?>> getDeviceExtensionPoints() {
        return List.of(new TclDeviceExtension(accounts));
    }
    @Override public boolean isFreeModule() { return true; }
    // SDK opt-in is necessary, but the public release still needs real Maker validation.
    @Override public boolean isMakerEditionCompatible() { return true; }
}
