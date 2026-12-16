package com.miac.tcl.gateway;

import com.inductiveautomation.ignition.gateway.dataroutes.openapi.annotations.*;
import com.inductiveautomation.ignition.gateway.secrets.SecretConfig;
import com.inductiveautomation.ignition.gateway.web.nav.FormFieldType;

public record TclDeviceConfig(General general) {
    public record General(
            @FormCategory("GENERAL") @Label("Device ID") @FormField(FormFieldType.TEXT) @Required
            @Description("Device ID from TCL Home > More device information. This is not an IP address.") String deviceId,
            @FormCategory("GENERAL") @Label("TCL Home username") @FormField(FormFieldType.TEXT) @Required String username,
            @FormCategory("GENERAL") @Label("TCL Home password") @FormField(FormFieldType.SECRET) @Required SecretConfig password,
            @FormCategory("GENERAL") @Label("Poll interval (seconds)") @FormField(FormFieldType.NUMBER)
            @DefaultValue("30") @Description("10 to 3600 seconds. Cloud data can contain older device reports.") int pollSeconds) {
        @Override public String toString() { return "TclDeviceSettings[credentials redacted]"; }
    }
}
