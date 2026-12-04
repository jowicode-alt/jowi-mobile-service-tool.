# JOWI MOBILE SERVICE TOOL

Android USB-host diagnostics and protocol-aware service utilities.

## Implemented protocol support

- **USB discovery:** Android USB Host enumeration, permission requests, descriptor and endpoint inspection.
- **Fastboot:** Matches the Fastboot USB interface signature (class 0xFF, subclass 0x42, protocol 0x03) with bulk IN/OUT endpoints. Implements Fastboot getvar queries, reboot, reboot-bootloader, and a confirmation-gated userdata erase that is blocked unless the device reports the bootloader unlocked.
- **ADB:** Direct Android USB ADB client using Kadb 2.1.5. Performs ADB transport negotiation and RSA host authentication, then runs target diagnostics (`getprop`, `id`), lists third-party packages, and supports authorised reboot, recovery and bootloader commands. The target must expose ADB, have USB debugging enabled, and approve the host key. The target-side RSA approval is separate from Android USB-host permission.
- **MTP/PTP:** Native Android `MtpDevice` session over USB. Reads storage metadata and lists files and folders recursively, including paths, types, and sizes, with a depth and object-count limit. Native object export/import methods are present in the MTP client, but the user-facing file-picker/browser workflow is not yet complete.
- **Samsung Download Mode/Odin:** Implements the actual `ODIN` → `LOKE` USB handshake, session negotiation, protocol-version/capability readout, and read-only model-code query. Firmware flashing, PIT parsing/validation, partition mapping, and end-to-end flash verification are not implemented.
- **MediaTek Preloader/BROM:** Candidate inspection only. An authorised, compatible Download Agent and device-specific secure-boot authentication are not implemented.
- **KG/MDM:** No official KG/MDM status verification or authorised management integration is implemented yet. No bypass or financing-control removal.
- **Recovery:** Candidate diagnostics only. Recovery UI remains the supported route for a user-initiated factory reset; ADB sideload is not a generic shell or wipe interface. Recovery cannot be positively identified from the generic ADB USB descriptor alone.

## Remaining implementation status

Remaining work: complete the MTP file-picker/browser workflow; implement and validate Samsung PIT parsing and safe firmware transfer/partition matching before enabling writes; integrate an authorised, device-compatible MediaTek Download Agent and secure-boot authentication; and integrate the actual KG/MDM provider APIs after the provider and authorised API credentials are configured. No detection-only operation is described as a completed service.

## Important limitations

A VID/PID or interface signature is a discovery hint, not proof that a device is ready to accept a protocol session. Android USB Host can only see devices that the host OS exposes. ADB requires USB debugging and target-side RSA approval. OEM bootloader and secure-boot policies remain enforced.

This application does not bypass financing controls, device-owner restrictions, KG/Knox, MDM, FRP, or secure-boot authentication. It does not provide arbitrary IMEI/serial reassignment, flashing, partition writes, or bootloader unlock operations.

## Build

GitHub Actions builds the debug APK using Java 17 and the repository's Gradle configuration.
