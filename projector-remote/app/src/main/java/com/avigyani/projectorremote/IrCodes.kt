package com.avigyani.projectorremote

/**
 * EXPERIMENTAL: guesses for the POWER key of generic Chinese Android projector remotes (NEC protocol).
 * None of these are confirmed for the "Play V201". The user cycles through them and saves the one that works.
 *
 * address: 8-bit (0x00-0xFF -> sent as addr, ~addr) or 16-bit extended NEC (sent low byte, high byte).
 */
data class IrCode(val label: String, val address: Int, val command: Int, val extended: Boolean = false)

object IrCodes {
    val POWER = listOf(
        IrCode("NEC 0x00 / 0x45", 0x00, 0x45),
        IrCode("NEC 0x00 / 0x12", 0x00, 0x12),
        IrCode("NEC 0x00 / 0x02", 0x00, 0x02),
        IrCode("NEC 0x00 / 0x40", 0x00, 0x40),
        IrCode("NEC 0x00 / 0x0D", 0x00, 0x0D),
        IrCode("NEC 0x01 / 0x12", 0x01, 0x12),
        IrCode("NEC 0x04 / 0x08", 0x04, 0x08),
        IrCode("NEC 0x80 / 0x12", 0x80, 0x12),
        IrCode("NEC 0x40 / 0x12", 0x40, 0x12),
        IrCode("NEC 0x20 / 0x02", 0x20, 0x02),
        IrCode("NECx 0xFE01 / 0x15", 0xFE01, 0x15, extended = true),
        IrCode("NECx 0x7F80 / 0x0A", 0x7F80, 0x0A, extended = true),
    )

    /** Builds an NEC frame (microsecond on/off pattern) for ConsumerIrManager.transmit at 38 kHz. */
    fun necPattern(code: IrCode): IntArray {
        val bytes = if (code.extended) {
            intArrayOf(code.address and 0xFF, (code.address shr 8) and 0xFF, code.command and 0xFF, code.command.inv() and 0xFF)
        } else {
            intArrayOf(code.address and 0xFF, code.address.inv() and 0xFF, code.command and 0xFF, code.command.inv() and 0xFF)
        }
        val p = ArrayList<Int>(68)
        p.add(9000); p.add(4500) // leader
        for (b in bytes) {
            for (i in 0 until 8) { // LSB first
                p.add(562)
                p.add(if ((b shr i) and 1 == 1) 1687 else 562)
            }
        }
        p.add(562) // stop bit
        return p.toIntArray()
    }
}
