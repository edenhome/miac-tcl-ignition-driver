# Development module signing certificate

`miac-tcl-development.cer` is the public certificate for the project's self-signed development builds. It contains no private key. This certificate is not issued by a public certificate authority and does not imply production certification.

- Subject: `CN=MIAC TCL Development Test, O=M.I.A.C. Automation, C=TH`
- Validity: 16 December 2026 12:58:58 to 16 December 2031 12:58:58, Asia/Bangkok (UTC+7).
- Key: RSA 3072-bit; certificate and module signatures use SHA-256 with RSA.
- SHA-256 fingerprint: `29:99:D5:E4:9D:19:6C:1B:57:E1:9F:28:D2:20:E7:D0:BA:11:67:A3:52:A6:7B:D8:58:0B:1B:E2:73:AC:AB:AC`

The certificate was renewed using the existing signing key. Its fingerprint differs from the original three-year certificate, so a Gateway may require acceptance of this certificate when installing the renewed build. Verify the fingerprint above at the normal module installation prompt.

The current local signed artifact is `build/distributions/miac-tcl-home-0.1.1.2026121617-signed.modl`. It uses the same five-year certificate above. All eight module file signatures were verified after signing, and the signed payload matches the unsigned 0.1.1 (b2026121617) package. Version 0.1.1 targets Ignition 8.3.1 and newer to correct the 8.3.2 minimum in the original 0.1.0 package.

Private keys, encrypted signing credentials and archived certificates remain excluded from Git. GitHub Actions produces unsigned builds; the presence of this public certificate does not make those artifacts signed.
