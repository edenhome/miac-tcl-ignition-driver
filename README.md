# MIAC TCL Home Driver for Ignition

An experimental native Java device driver for TCL Home air conditioners. Add one Ignition device connection per aircon using its TCL device ID and account credentials, then browse its OPC UA values into tags for Perspective or other Ignition clients.

**Status: experimental development build, version 0.1.1 (b2026121617).** Compiles against the Ignition 8.3.1 SDK and has automated protocol tests. A self-signed build has been installed on Ignition Standard 8.3.2; module startup, device configuration, cloud connection, OPC browsing, live reads and persistent tag subscriptions have been verified with a real aircon. Power/setpoint writes through Ignition remain untested. Maker compatibility is enabled in the module hook but remains untested. This is an independent community project, not an official TCL or Inductive Automation product.

## Features

- Per-device configuration: device ID, TCL Home username/password, and poll interval (default 30 seconds, minimum 10).
- Shared cloud sessions for devices using the same account credentials.
- Reported power, setpoint, room temperature, online state, fault data and diagnostics.
- Writable power and whole-degree setpoint, 16–31 °C.
- Commands are confirmed against reported cloud state; accepting a write is not confirmation that the aircon changed.
- Temperatures are exposed in Celsius, including devices reporting Fahrenheit.
- Passwords use Ignition's secret configuration field; cloud tokens remain in memory.

## Requirements

Ignition 8.3.1 or newer with the OPC UA module, a supported TCL Home account with password login, and aircons already paired in TCL Home. OTP-only login is not implemented. The Gateway needs HTTPS access to TCL's account/cloud services and the account's AWS Cognito/IoT region. This implementation uses the cloud protocol; a local IP address is not required and offline LAN control is not implemented.

TCL Home cloud services and models vary by region. Support for every TCL model or account region is not established.

## Build

Install JDK 17 or newer, then run:

```powershell
.\gradlew.bat --no-daemon test validateModule
```

On Linux/macOS use `bash gradlew --no-daemon test validateModule`.

The output is `build/distributions/miac-tcl-home-0.1.1.2026121617-unsigned.modl`. The build downloads the Ignition SDK for compilation; SDK jars are not packaged into the module. `core` contains the cloud client and protocol tests; `gateway` provides Ignition device configuration and OPC UA nodes.

The initial artifact is **unsigned** and is not a ready-to-install production release. Sign it with the official [Ignition module signer](https://github.com/inductiveautomation/module-signer) and your own signing identity before installation. Keep signing keys outside version control. Follow the Gateway's normal module installation, certificate trust and restart process. Do not disable certificate verification to work around signing or HTTPS errors.

Local development builds have also been signed using the project's self-signed certificate, renewed through 16 December 2031. See the [public certificate, fingerprint and signing notes](certificates/README.md) when testing that signed build on another Gateway. CI artifacts remain unsigned.

## Configure a device

1. Install the signed module on a test Gateway with OPC UA available.
2. Under device connections choose **TCL Home Aircon**.
3. Enter a connection name, the device ID shown in TCL Home's **More device information**, username, password and poll interval.
4. Repeat for each aircon. Devices with identical account credentials share authentication in memory.
5. Browse the device in Ignition's OPC Browser, create tags, and bind the tags in Perspective.

On Ignition 8.3.2, use Designer's OPC Browser to inspect live values. The Gateway OPC Quick Client was added in [8.3.3](https://inductiveautomation.com/downloads/releasenotes/8.3.3).

Credentials must belong to an account containing the configured device. An unknown ID or offline device cannot receive commands through this driver.

For reusable tag instances, import the [TCL_Aircon UDT](ignition/TCL_Aircon.json) and set its DeviceConnection parameter to the Gateway device connection name. See [UDT setup](ignition/README.md). The definition and live instance bindings have been validated on Standard 8.3.2.

## Tags

| Tag | Type | Access / meaning |
| --- | --- | --- |
| DeviceId / DeviceName | String | Read-only identity |
| Online | Boolean | Device online flag reported by the cloud |
| CloudConnected | Boolean | Last cloud read succeeded |
| Power | Boolean | Read/write reported power |
| Setpoint | Double | Read/write; whole degrees, 16–31 °C |
| RoomTemperature | Double | Read-only °C |
| LastCloudRead | DateTime | Time of successful retrieval, not a device heartbeat |
| PowerLastChanged / SetpointLastChanged / TemperatureLastChanged | DateTime | Per-field cloud metadata timestamps |
| FaultCodes | String | Reported fault JSON |
| CommandPending | Boolean | Command awaiting reported-state confirmation |
| LastCommandResult | String | Confirmation, rejection or timeout details |

A successful OPC write means the request was queued. Watch `CommandPending` and `LastCommandResult`, and use the reported Power/Setpoint values for feedback. Confirmation waits up to 30 seconds. The driver does not automatically resend a failed command. A value already matching the request cannot prove a new physical transition.

Cloud shadows are cached reports and can be stale even when retrieval succeeds. Check Online, timestamps and tag quality. Communication failures produce bad communication quality; offline reports retain values with uncertain quality. Missing measurements are not replaced with zero.

## Security and troubleshooting

Keep account credentials, Gateway backups, tokens, signing keys and device exports out of public issues. Use Ignition's normal access controls to restrict writes. TLS validation is enabled using the Gateway JVM's trusted certificates. If a corporate proxy or antivirus inspects HTTPS, configure its authorized CA in the Gateway JVM trust store; Windows browser trust alone may not be enough.

Authentication failures are rate-limited. Check password login in TCL Home first. This driver uses undocumented vendor cloud interfaces that can change without notice. It does not provide a safety interlock or guaranteed control availability.

## Validation and contributions

Automated tests cover cloud authentication and refresh, shared sessions, AWS request signatures, command payloads, rejected writes, host restrictions and reported-state behavior. They use synthetic fixtures and do not log into a real account. Local Standard 8.3.2 testing has verified signed module installation, startup after Gateway restart, device creation with an embedded password secret, a connected real aircon, discovery of all 14 OPC nodes, and persistent OPC tags. Power, temperatures, connectivity and command diagnostics read with Good quality; room temperature and cloud-read timestamps updated during testing. Remaining work includes OPC write tests, multi-device soak testing, and Maker testing.

Bug reports should include Gateway/module versions, model/region, and sanitized error messages. Never include account passwords or tokens. MIT licensed; see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Version 0.1.1 compatibility correction

The original 0.1.0 package required Ignition 8.3.2 and could not load on 8.3.1. Version 0.1.1 lowers both the compile SDK and module minimum to 8.3.1. Module ID, device type, configuration schema and OPC paths are unchanged. Install the signed 0.1.1 package as an upgrade to the existing module. The UDT does not need reimporting. The 8.3.1 SDK build, all 12 protocol tests, module descriptor validation and signed-file verification pass. Runtime validation of 0.1.1 on an 8.3.1 Gateway remains to be completed.

## Release identity and bundled documentation

Release version, build number and minimum Ignition version are configured in `gradle.properties`. The descriptor stores the four-part version `0.1.1.2026121617`; Ignition displays it as **0.1.1 (b2026121617)**. Build numbers must be positive signed 32-bit integers. Increase the checked-in build number for each new published package; do not silently reuse a release identity for different contents.

The bundled documentation is generated from `module/doc/index.html` with the same release settings as the descriptor. The Gateway module Documentation menu opens the installation, configuration, UDT, OPC node and troubleshooting guide. A copy of `TCL_Aircon.json` is included alongside it for download. Package validation checks the displayed release identity, resolved placeholders and exact UDT contents.

Use `build/distributions/miac-tcl-home-0.1.1.2026121617-signed.modl` for this release. Earlier 0.1.1 packages without an explicit build number are superseded.

For build 2026121617, the Ignition SDK Version parser confirms the display string `0.1.1 (b2026121617)`. All eight file signatures, the minimum version 8.3.1, generated documentation, the relative UDT download link and exact signed/unsigned payload equality were verified. Build 2026121617 has not been installed on the main Gateway. The preceding build 2026121616 was installed; its documentation and UDT URLs returned HTTP 200 when addressed directly, while the menu link contained an extra doc/ prefix.

Build 2026121617 corrects the documentation menu: the module descriptor names `index.html`, relative to Ignition's documentation root. The HTML stays packaged at `doc/index.html`. Validation checks the resolved `doc/` plus descriptor path, preventing a repeated folder prefix.
