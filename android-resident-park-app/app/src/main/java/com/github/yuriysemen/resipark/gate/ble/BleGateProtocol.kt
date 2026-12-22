package com.github.yuriysemen.resipark.gate.ble

import java.util.UUID

/**
 * The gate controller's Bluetooth LE interface (REQ-047 §6, esp32-gate-driver/DESIGN.md §6).
 * Must match esp32-gate-driver/src/gate_config.h.
 */
object BleGateProtocol {
    const val DEVICE_NAME = "ResiPark-Gate"
    val SERVICE: UUID = UUID.fromString("0bc582c9-39d8-4056-a520-28880865caff")
    val STATE: UUID = UUID.fromString("4e62b17d-7a67-4612-8705-f132ed9c7397")
    val COMMAND: UUID = UUID.fromString("680967db-c21a-436d-b554-00ce198c9cf7")
    val RESULT: UUID = UUID.fromString("3121bfee-92f5-45dc-ac6a-dd7676abcd4a")
    val INFO: UUID = UUID.fromString("2a69d4d6-b9ac-447e-97c5-9d209e8732a5")
    /** Standard Client Characteristic Configuration descriptor, to turn notifications on. */
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    const val MTU = 185

    const val AUTO_CLOSE_MIN_S = 5
    const val AUTO_CLOSE_MAX_S = 300
    const val DEFAULT_AUTO_CLOSE_S = 20

    /**
     * Development secret, used until one is entered in "Gate controller…". It is committed (same as
     * esp32-gate-driver/src/secrets_dev.h), so it's fine for the bench but not for a real gate:
     * flash the controller with its own secrets.h and enter that secret in the app.
     */
    const val DEV_SECRET_HEX = "f814ad0acf967755467ad0d299bc0af6d343d0f1b4311eed3d347ff7a461e9b0"
}
