# TCL aircon UDT

`TCL_Aircon.json` is a UDT definition exported from Ignition Standard 8.3.2. It contains the driver's 14 OPC members with parameter bindings. Import it into the desired provider's **UDT Definitions** tab in Designer.

## Add another aircon

1. Create a **TCL Home Aircon** device connection on the Gateway with that aircon's device ID and account credentials.
2. In Designer, create a `TCL_Aircon` UDT instance in the desired tag folder.
3. Set **DeviceConnection** to the exact Gateway device connection name, including spaces and case. This is the connection name, not the TCL device ID or its IP address.
4. Leave **OpcServer** as `Ignition OPC UA Server` unless the OPC connection has a different name.
5. Check `CloudConnected`, `Online`, tag quality, and `LastCloudRead`. The default device name `TCL_Aircon_01` is a placeholder and must match a real connection before values can resolve.

Each instance inherits the tags and OPC bindings from the definition. Temperatures use Celsius. Power and Setpoint retain the driver's writable OPC nodes; accepting a write is not device confirmation, so monitor CommandPending and LastCommandResult.

The UDT contains no account credentials. Authentication and cloud polling belong to the Gateway device connection. Creating a UDT instance does not create another device connection.

## Validation

A parameterized instance resolved its OPC paths and returned Good-quality power, setpoint, room temperature and connectivity values on Standard 8.3.2. An existing folder was backed up and replaced by a UDT instance at the same tag path; its live readings remained Good. Maker and writes through Ignition remain untested.
