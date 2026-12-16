package com.miac.tcl.gateway;

import com.inductiveautomation.ignition.gateway.config.ValidationErrors;
import com.inductiveautomation.ignition.gateway.dataroutes.openapi.SchemaUtil;
import com.inductiveautomation.ignition.gateway.opcua.server.api.*;
import com.inductiveautomation.ignition.gateway.web.nav.*;
import com.miac.tcl.core.SharedAccounts;
import java.util.Optional;
import java.util.Set;

public final class TclDeviceExtension extends DeviceExtensionPoint<TclDeviceConfig> {
    public static final String TYPE_ID = "miac.tcl.home.aircon";
    private final SharedAccounts accounts;
    public TclDeviceExtension(SharedAccounts accounts) {
        super(TYPE_ID, "TclDevice.Meta.DisplayName", "TclDevice.Meta.Description", TclDeviceConfig.class);
        this.accounts = accounts;
    }
    @Override protected Device createDevice(DeviceContext context, DeviceProfileConfig profile, TclDeviceConfig config) {
        return new TclDevice(context, config, accounts);
    }
    @Override public Optional<WebUiComponent> getWebUiComponent(ComponentType type) {
        return Optional.of(new ExtensionPointResourceForm(DEVICE_RESOURCE_TYPE, "Device Connection", TYPE_ID,
                SchemaUtil.fromType(DeviceProfileConfig.class), SchemaUtil.fromType(TclDeviceConfig.class), Set.of()));
    }
    @Override protected void validate(TclDeviceConfig config, ValidationErrors.Builder errors) {
        errors.check(config.general() != null, "TCL settings are required");
        if (config.general() == null) return;
        var settings = config.general();
        errors.check(settings.deviceId() != null && !settings.deviceId().isBlank() && settings.deviceId().length() <= 128,
                "A valid TCL device ID is required");
        errors.check(settings.username() != null && !settings.username().isBlank(), "Username is required");
        errors.check(settings.password() != null, "Password is required");
        errors.check(settings.pollSeconds() >= 10 && settings.pollSeconds() <= 3600, "Poll interval must be 10–3600 seconds");
    }
}
