# JOWI MOBILE SERVICE TOOL

Android USB-host diagnostics and protocol-aware service utilities.

## Implemented protocol support

- **USB discovery:** Android USB Host enumeration, permission requests, descriptor and endpoint inspection.
- **Fastboot:** Matches the Fastboot USB interface signature (class 0xFF, subclass 0x42, protocol 0x03) with bulk IN/OUT endpoints. Implements Fastboot getvar queries, reboot, reboot-bootloader, and a confirmation-gated userdata erase that is blocked unless the device reports the bootloader unlocked.
- **ADB:** Direct Android USB ADB client using Kadb 2.1.5. Performs ADB transport negotiation and RSA host authentication, then runs read-only target diagnostics (`getprop`, `id`). The target must expose ADB, have USB debugging enabled, and approve the host key. The target-side RSA approval is separate from Android USB-host permission.
- **MTP/PTP:** Native Android `MtpDevice` session over USB. Reads storage-volume metadata and displays up to 120 root object names, file/folder types, and sizes per storage. Read-only; no file deletion, copy, or reset.
- **Samsung Download Mode/Odin:** Samsung USB candidate inspection only. Odin protocol operations are not implemented.
- **MediaTek Preloader/BROM:** Candidate inspection only. No Download Agent, secure-boot authentication, partition writing, or reset operation.
- **Recovery:** Candidate diagnostics only. Recovery UI remains the supported route for a user-initiated factory reset; ADB sideload is not a generic shell or wipe interface. Recovery cannot be positively identified from the generic ADB USB descriptor alone.

## Important limitations

A VID/PID or interface signature is a discovery hint, not proof that a device is ready to accept a protocol session. Android USB Host can only see devices that the host OS exposes. ADB requires USB debugging and target-side RSA approval. OEM bootloader and secure-boot policies remain enforced.

This application does not bypass financing controls, device-owner restrictions, KG/Knox, MDM, FRP, or secure-boot authentication. It does not provide arbitrary IMEI/serial reassignment, flashing, partition writes, or bootloader unlock operations.

## Build

GitHub Actions builds the debug APK using Java 17 and the repository's Gradle configuration.
