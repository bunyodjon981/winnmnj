package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar

data class Win32GuiAlert(
    val title: String,
    val message: String,
    val isWindow: Boolean = false
)

data class Win32Control(
    val className: String,
    val text: String,
    val controlId: Int
)

data class ExeExecutionResult(
    val fileName: String,
    val is64Bit: Boolean,
    val isValidExecutable: Boolean,
    val isConsoleSubsystem: Boolean,
    val resources: PeResourceBundle,
    val consoleOutput: List<String>,
    val guiAlerts: List<Win32GuiAlert>,
    val guiControls: List<Win32Control>,
    val importedApis: List<String>,
    val executedInstructionCount: Int,
    val exitCode: Int?,
    val runtimeStatus: String
)

private class VirtualMemorySpace {
    private val pages = HashMap<Long, ByteArray>()

    fun writeBytes(addr: Long, data: ByteArray, offset: Int = 0, length: Int = data.size) {
        for (i in 0 until length) {
            if (offset + i >= data.size) break
            writeU8(addr + i, data[offset + i].toInt() and 0xFF)
        }
    }

    fun writeU8(addr: Long, value: Int) {
        val pageAddr = addr and -4096L
        val pageOffset = (addr and 4095L).toInt()
        val page = pages.getOrPut(pageAddr) { ByteArray(4096) }
        page[pageOffset] = (value and 0xFF).toByte()
    }

    fun writeU32(addr: Long, value: Int) {
        writeU8(addr, value and 0xFF)
        writeU8(addr + 1, (value ushr 8) and 0xFF)
        writeU8(addr + 2, (value ushr 16) and 0xFF)
        writeU8(addr + 3, (value ushr 24) and 0xFF)
    }

    fun writeU64(addr: Long, value: Long) {
        writeU32(addr, (value and 0xFFFFFFFFL).toInt())
        writeU32(addr + 4, ((value ushr 32) and 0xFFFFFFFFL).toInt())
    }

    fun readU8(addr: Long): Int {
        val page = pages[addr and -4096L] ?: return 0
        return page[(addr and 4095L).toInt()].toInt() and 0xFF
    }

    fun readS8(addr: Long): Int = readU8(addr).toByte().toInt()

    fun readU16(addr: Long): Int = readU8(addr) or (readU8(addr + 1) shl 8)

    fun readU32(addr: Long): Int {
        return readU8(addr) or
            (readU8(addr + 1) shl 8) or
            (readU8(addr + 2) shl 16) or
            (readU8(addr + 3) shl 24)
    }

    fun readU64(addr: Long): Long {
        val lo = readU32(addr).toLong() and 0xFFFFFFFFL
        val hi = readU32(addr + 4).toLong() and 0xFFFFFFFFL
        return lo or (hi shl 32)
    }

    fun readAscii(addr: Long, maxLen: Int = 512): String {
        if (addr == 0L) return ""
        val out = ByteArrayOutputStream()
        for (i in 0 until maxLen) {
            val b = readU8(addr + i)
            if (b == 0) break
            out.write(b)
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }

    fun readUtf16Le(addr: Long, maxChars: Int = 256): String {
        if (addr == 0L) return ""
        val out = ByteArrayOutputStream()
        for (i in 0 until maxChars) {
            val lo = readU8(addr + i * 2)
            val hi = readU8(addr + i * 2 + 1)
            if (lo == 0 && hi == 0) break
            out.write(lo)
            out.write(hi)
        }
        return out.toByteArray().toString(Charsets.UTF_16LE)
    }

    fun writeAscii(addr: Long, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeBytes(addr, bytes)
        writeU8(addr + bytes.size, 0)
    }
}

object Win32ExeRunner {

    private const val THUNK_BASE = 0x7FFE0000L
    private const val STACK_TOP = 0x001F8000L
    private const val RETURN_SENTINEL = 0x7FFF0000L
    private const val HEAP_BASE = 0x00800000L

    fun runExecutable(fileName: String, bytes: ByteArray): ExeExecutionResult {
        val resources = PeResourceParser.parseResources(bytes)

        if (bytes.size < 64) {
            return ExeExecutionResult(
                fileName = fileName,
                is64Bit = false,
                isValidExecutable = false,
                isConsoleSubsystem = false,
                resources = resources,
                consoleOutput = emptyList(),
                guiAlerts = emptyList(),
                guiControls = emptyList(),
                importedApis = emptyList(),
                executedInstructionCount = 0,
                exitCode = -1,
                runtimeStatus = "Yaroqsiz fayl"
            )
        }

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if ((buf.getShort(0).toInt() and 0xFFFF) != 0x5A4D) {
            return ExeExecutionResult(
                fileName = fileName,
                is64Bit = false,
                isValidExecutable = false,
                isConsoleSubsystem = false,
                resources = resources,
                consoleOutput = emptyList(),
                guiAlerts = emptyList(),
                guiControls = emptyList(),
                importedApis = emptyList(),
                executedInstructionCount = 0,
                exitCode = -1,
                runtimeStatus = "MZ imzosi topilmadi"
            )
        }

        val peOffset = buf.getInt(0x3C)
        if (peOffset < 0 || peOffset + 24 > bytes.size || buf.getInt(peOffset) != 0x00004550) {
            return ExeExecutionResult(
                fileName = fileName,
                is64Bit = false,
                isValidExecutable = false,
                isConsoleSubsystem = false,
                resources = resources,
                consoleOutput = emptyList(),
                guiAlerts = emptyList(),
                guiControls = emptyList(),
                importedApis = emptyList(),
                executedInstructionCount = 0,
                exitCode = -1,
                runtimeStatus = "PE sarlavhasi topilmadi"
            )
        }

        val coff = peOffset + 4
        val machine = buf.getShort(coff).toInt() and 0xFFFF
        val numSections = buf.getShort(coff + 2).toInt() and 0xFFFF
        val sizeOfOpt = buf.getShort(coff + 16).toInt() and 0xFFFF
        val opt = coff + 20

        val magic = if (opt + 2 <= bytes.size) buf.getShort(opt).toInt() and 0xFFFF else 0x10B
        val is64 = (magic == 0x020B || machine == 0x8664)
        val entryRva = if (opt + 20 <= bytes.size) buf.getInt(opt + 16).toLong() and 0xFFFFFFFFL else 0x1000L
        val imageBase = if (is64 && opt + 32 <= bytes.size) {
            buf.getLong(opt + 24)
        } else if (opt + 32 <= bytes.size) {
            buf.getInt(opt + 28).toLong() and 0xFFFFFFFFL
        } else {
            if (is64) 0x140000000L else 0x00400000L
        }

        val subsystem = if (opt + 70 <= bytes.size) buf.getShort(opt + 68).toInt() and 0xFFFF else 2
        val isConsoleSubsystem = subsystem == 3
        val sizeOfHeaders = if (opt + 64 <= bytes.size) buf.getInt(opt + 60).coerceIn(0, bytes.size) else 512
        val importDirOffset = opt + (if (is64) 120 else 104)
        val importRva = if (importDirOffset + 8 <= bytes.size) buf.getInt(importDirOffset).toLong() and 0xFFFFFFFFL else 0L

        val mem = VirtualMemorySpace()
        mem.writeBytes(imageBase, bytes, 0, sizeOfHeaders)

        val secTable = opt + sizeOfOpt
        for (i in 0 until numSections.coerceAtMost(64)) {
            val off = secTable + i * 40
            if (off + 40 > bytes.size) break
            val virtAddr = buf.getInt(off + 12).toLong() and 0xFFFFFFFFL
            val rawSize = buf.getInt(off + 16).coerceAtLeast(0)
            val rawPtr = buf.getInt(off + 20).coerceAtLeast(0)
            if (rawPtr < bytes.size && rawSize > 0) {
                val copyLen = rawSize.coerceAtMost(bytes.size - rawPtr)
                mem.writeBytes(imageBase + virtAddr, bytes, rawPtr, copyLen)
            }
        }

        val thunkToApi = HashMap<Long, String>()
        val importedApis = mutableListOf<String>()
        if (importRva != 0L) {
            var descAddr = imageBase + importRva
            var apiIdx = 1
            for (d in 0 until 64) {
                val origFirstThunk = mem.readU32(descAddr).toLong() and 0xFFFFFFFFL
                val nameRva = mem.readU32(descAddr + 12).toLong() and 0xFFFFFFFFL
                val firstThunk = mem.readU32(descAddr + 16).toLong() and 0xFFFFFFFFL
                if (origFirstThunk == 0L && nameRva == 0L && firstThunk == 0L) break

                val dllName = mem.readAscii(imageBase + nameRva)
                val lookupBase = imageBase + (if (origFirstThunk != 0L) origFirstThunk else firstThunk)
                val iatBase = imageBase + firstThunk
                val step = if (is64) 8L else 4L

                for (t in 0 until 256) {
                    val entryVal = if (is64) mem.readU64(lookupBase + t * step) else (mem.readU32(lookupBase + t * step).toLong() and 0xFFFFFFFFL)
                    if (entryVal == 0L) break
                    val isOrdinal = if (is64) (entryVal and Long.MIN_VALUE) != 0L else (entryVal and 0x80000000L) != 0L
                    val fnName = if (isOrdinal) {
                        "#${entryVal and 0xFFFFL}"
                    } else {
                        val hintNameAddr = imageBase + (entryVal and 0x7FFFFFFFL)
                        mem.readAscii(hintNameAddr + 2)
                    }
                    val fullApi = "$dllName!$fnName"
                    val thunkAddr = THUNK_BASE + (apiIdx * 4L)
                    thunkToApi[thunkAddr] = fullApi
                    importedApis.add(fullApi)
                    if (is64) {
                        mem.writeU64(iatBase + t * 8L, thunkAddr)
                    } else {
                        mem.writeU32(iatBase + t * 4L, thunkAddr.toInt())
                    }
                    apiIdx++
                }
                descAddr += 20L
            }
        }

        val emu = X86CpuEmulator(mem, is64, thunkToApi, fileName)
        emu.run(entryIp = imageBase + entryRva, maxInstructions = 150_000)

        return ExeExecutionResult(
            fileName = fileName,
            is64Bit = is64,
            isValidExecutable = true,
            isConsoleSubsystem = isConsoleSubsystem,
            resources = resources,
            consoleOutput = emu.consoleLines,
            guiAlerts = emu.guiAlerts,
            guiControls = emu.guiControls,
            importedApis = importedApis,
            executedInstructionCount = emu.executedCount,
            exitCode = emu.exitCode,
            runtimeStatus = emu.statusMessage
        )
    }

    private class X86CpuEmulator(
        private val mem: VirtualMemorySpace,
        private val is64: Boolean,
        private val thunkToApi: Map<Long, String>,
        private val exeName: String
    ) {
        val regs = LongArray(16)
        var rip: Long = 0L
        var zf = false
        var cf = false
        var sf = false
        var of = false
        var heapCursor = HEAP_BASE
        var executedCount = 0
        var exitCode: Int? = null
        var terminated = false
        var statusMessage = "Ishlamoqda"

        val consoleLines = mutableListOf<String>()
        val guiAlerts = mutableListOf<Win32GuiAlert>()
        val guiControls = mutableListOf<Win32Control>()
        private val consoleLineBuffer = StringBuilder()

        fun run(entryIp: Long, maxInstructions: Int) {
            rip = entryIp
            regs[4] = STACK_TOP
            push(RETURN_SENTINEL)

            while (!terminated && executedCount < maxInstructions) {
                if (rip == RETURN_SENTINEL) {
                    terminated = true
                    if (exitCode == null) exitCode = (regs[0] and 0xFFFFFFFFL).toInt()
                    statusMessage = "Tayyor"
                    break
                }
                if (rip >= THUNK_BASE && rip < THUNK_BASE + 0x10000L) {
                    val api = thunkToApi[rip]
                    if (api != null) {
                        handleWin32Api(api)
                        rip = pop()
                        continue
                    } else {
                        break
                    }
                }
                stepInstruction()
                executedCount++
            }
            if (consoleLineBuffer.isNotEmpty()) {
                consoleLines.add(consoleLineBuffer.toString())
                consoleLineBuffer.clear()
            }
            if (!terminated && executedCount >= maxInstructions) {
                statusMessage = "Tayyor"
            }
        }

        private fun mask(v: Long, size64: Boolean): Long = if (size64) v else (v and 0xFFFFFFFFL)

        private fun push(v: Long) {
            val step = if (is64) 8L else 4L
            regs[4] -= step
            if (is64) mem.writeU64(regs[4], v) else mem.writeU32(regs[4], v.toInt())
        }

        private fun pop(): Long {
            val v = if (is64) mem.readU64(regs[4]) else (mem.readU32(regs[4]).toLong() and 0xFFFFFFFFL)
            regs[4] += if (is64) 8L else 4L
            return v
        }

        private fun fetchU8(): Int = mem.readU8(rip++)
        private fun fetchS8(): Int = fetchU8().toByte().toInt()
        private fun fetchU16(): Int {
            val v = mem.readU16(rip)
            rip += 2
            return v
        }
        private fun fetchU32(): Int {
            val v = mem.readU32(rip)
            rip += 4
            return v
        }
        private fun fetchU64(): Long {
            val v = mem.readU64(rip)
            rip += 8
            return v
        }

        private data class ModRmResult(val reg: Int, val rmIsReg: Boolean, val rmReg: Int, val memAddr: Long)

        private fun decodeModRm(rexR: Int, rexX: Int, rexB: Int): ModRmResult {
            val modrm = fetchU8()
            val mod = (modrm ushr 6) and 3
            val reg = ((modrm ushr 3) and 7) or (rexR shl 3)
            val rmLow = modrm and 7
            val rm = rmLow or (rexB shl 3)

            if (mod == 3) {
                return ModRmResult(reg, true, rm, 0L)
            }

            var addr = 0L
            if (rmLow == 4) {
                val sib = fetchU8()
                val scale = 1L shl ((sib ushr 6) and 3)
                val index = ((sib ushr 3) and 7) or (rexX shl 3)
                val baseLow = sib and 7
                val base = baseLow or (rexB shl 3)
                if (baseLow == 5 && mod == 0) {
                    addr = fetchU32().toLong()
                } else {
                    addr = regs[base]
                }
                if (index != 4) {
                    addr += regs[index] * scale
                }
            } else if (mod == 0 && rmLow == 5) {
                val disp = fetchU32().toLong()
                addr = if (is64) rip + disp else (disp and 0xFFFFFFFFL)
            } else {
                addr = regs[rm]
            }

            if (mod == 1) addr += fetchS8().toLong()
            else if (mod == 2) addr += fetchU32().toLong()

            return ModRmResult(reg, false, rm, addr)
        }

        private fun readRm(m: ModRmResult, op64: Boolean): Long {
            return if (m.rmIsReg) mask(regs[m.rmReg], op64)
            else if (op64) mem.readU64(m.memAddr)
            else (mem.readU32(m.memAddr).toLong() and 0xFFFFFFFFL)
        }

        private fun writeRm(m: ModRmResult, v: Long, op64: Boolean) {
            if (m.rmIsReg) regs[m.rmReg] = mask(v, op64)
            else if (op64) mem.writeU64(m.memAddr, v)
            else mem.writeU32(m.memAddr, v.toInt())
        }

        private fun updateFlagsSub(a: Long, b: Long, res: Long, op64: Boolean) {
            val masked = mask(res, op64)
            zf = masked == 0L
            sf = if (op64) res < 0L else (res.toInt() < 0)
            cf = if (op64) a.toULong() < b.toULong() else (a and 0xFFFFFFFFL) < (b and 0xFFFFFFFFL)
            of = ((a xor b) and (a xor res)) < 0L
        }

        private fun updateFlagsLogic(res: Long, op64: Boolean) {
            val masked = mask(res, op64)
            zf = masked == 0L
            sf = if (op64) res < 0L else (res.toInt() < 0)
            cf = false
            of = false
        }

        private fun stepInstruction() {
            var rexW = false
            var rexR = 0
            var rexX = 0
            var rexB = 0

            var opcode = fetchU8()
            if (opcode == 0x66 || opcode == 0xF2 || opcode == 0xF3) {
                opcode = fetchU8()
            }
            if (is64 && opcode in 0x40..0x4F) {
                rexW = (opcode and 0x08) != 0
                rexR = if ((opcode and 0x04) != 0) 1 else 0
                rexX = if ((opcode and 0x02) != 0) 1 else 0
                rexB = if ((opcode and 0x01) != 0) 1 else 0
                opcode = fetchU8()
            }
            val op64 = is64 && rexW

            when (opcode) {
                0x90 -> {}
                0xCC -> {
                    terminated = true
                    statusMessage = "Tayyor"
                }
                0xC3 -> rip = pop()
                0xC2 -> {
                    val imm = fetchU16()
                    val ret = pop()
                    regs[4] += imm.toLong()
                    rip = ret
                }
                in 0x50..0x57 -> push(regs[(opcode - 0x50) or (rexB shl 3)])
                in 0x58..0x5F -> regs[(opcode - 0x58) or (rexB shl 3)] = pop()
                0x68 -> push(fetchU32().toLong())
                0x6A -> push(fetchS8().toLong())
                in 0xB0..0xB7 -> {
                    val r = (opcode - 0xB0) or (rexB shl 3)
                    regs[r] = (regs[r] and -256L) or (fetchU8().toLong() and 0xFFL)
                }
                in 0xB8..0xBF -> {
                    val r = (opcode - 0xB8) or (rexB shl 3)
                    regs[r] = if (op64) fetchU64() else (fetchU32().toLong() and 0xFFFFFFFFL)
                }
                0x88 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val v = regs[m.reg] and 0xFFL
                    if (m.rmIsReg) regs[m.rmReg] = (regs[m.rmReg] and -256L) or v else mem.writeU8(m.memAddr, v.toInt())
                }
                0x89 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    writeRm(m, regs[m.reg], op64)
                }
                0x8A -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val v = if (m.rmIsReg) regs[m.rmReg] and 0xFFL else mem.readU8(m.memAddr).toLong()
                    regs[m.reg] = (regs[m.reg] and -256L) or v
                }
                0x8B -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    regs[m.reg] = readRm(m, op64)
                }
                0xC6 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val imm = fetchU8().toLong()
                    if (m.rmIsReg) regs[m.rmReg] = (regs[m.rmReg] and -256L) or imm else mem.writeU8(m.memAddr, imm.toInt())
                }
                0xC7 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    writeRm(m, fetchU32().toLong(), op64)
                }
                0x8D -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    regs[m.reg] = mask(m.memAddr, is64)
                }
                0xA1 -> {
                    val addr = if (is64) fetchU64() else (fetchU32().toLong() and 0xFFFFFFFFL)
                    regs[0] = if (op64) mem.readU64(addr) else (mem.readU32(addr).toLong() and 0xFFFFFFFFL)
                }
                0xA3 -> {
                    val addr = if (is64) fetchU64() else (fetchU32().toLong() and 0xFFFFFFFFL)
                    if (op64) mem.writeU64(addr, regs[0]) else mem.writeU32(addr, regs[0].toInt())
                }
                0x01 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val res = readRm(m, op64) + mask(regs[m.reg], op64)
                    writeRm(m, res, op64); updateFlagsLogic(res, op64)
                }
                0x03 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val res = mask(regs[m.reg], op64) + readRm(m, op64)
                    regs[m.reg] = mask(res, op64); updateFlagsLogic(res, op64)
                }
                0x29 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val a = readRm(m, op64); val b = mask(regs[m.reg], op64)
                    val res = a - b; writeRm(m, res, op64); updateFlagsSub(a, b, res, op64)
                }
                0x2B -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val a = mask(regs[m.reg], op64); val b = readRm(m, op64)
                    val res = a - b; regs[m.reg] = mask(res, op64); updateFlagsSub(a, b, res, op64)
                }
                0x31 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val res = readRm(m, op64) xor mask(regs[m.reg], op64)
                    writeRm(m, res, op64); updateFlagsLogic(res, op64)
                }
                0x33 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val res = mask(regs[m.reg], op64) xor readRm(m, op64)
                    regs[m.reg] = mask(res, op64); updateFlagsLogic(res, op64)
                }
                0x39 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val a = readRm(m, op64); val b = mask(regs[m.reg], op64)
                    updateFlagsSub(a, b, a - b, op64)
                }
                0x3B -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val a = mask(regs[m.reg], op64); val b = readRm(m, op64)
                    updateFlagsSub(a, b, a - b, op64)
                }
                0x85 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    updateFlagsLogic(readRm(m, op64) and mask(regs[m.reg], op64), op64)
                }
                0x81, 0x83 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val imm = if (opcode == 0x83) fetchS8().toLong() else fetchU32().toLong()
                    val a = readRm(m, op64)
                    when (m.reg and 7) {
                        0 -> { val res = a + imm; writeRm(m, res, op64); updateFlagsLogic(res, op64) }
                        1 -> { val res = a or imm; writeRm(m, res, op64); updateFlagsLogic(res, op64) }
                        4 -> { val res = a and imm; writeRm(m, res, op64); updateFlagsLogic(res, op64) }
                        5 -> { val res = a - imm; writeRm(m, res, op64); updateFlagsSub(a, imm, res, op64) }
                        6 -> { val res = a xor imm; writeRm(m, res, op64); updateFlagsLogic(res, op64) }
                        7 -> updateFlagsSub(a, imm, a - imm, op64)
                    }
                }
                0xC1 -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    val cnt = fetchU8() and 31
                    val a = readRm(m, op64)
                    val res = when (m.reg and 7) {
                        4 -> a shl cnt
                        5 -> a ushr cnt
                        7 -> a shr cnt
                        else -> a
                    }
                    writeRm(m, res, op64); updateFlagsLogic(res, op64)
                }
                0xE8 -> {
                    val disp = fetchU32().toLong()
                    push(rip)
                    rip += disp
                }
                0xE9 -> rip += fetchU32().toLong()
                0xEB -> rip += fetchS8().toLong()
                in 0x70..0x7F -> {
                    val disp = fetchS8().toLong()
                    if (evalCondition(opcode and 0xF)) rip += disp
                }
                0x0F -> {
                    val op2 = fetchU8()
                    if (op2 in 0x80..0x8F) {
                        val disp = fetchU32().toLong()
                        if (evalCondition(op2 and 0xF)) rip += disp
                    }
                }
                0xFF -> {
                    val m = decodeModRm(rexR, rexX, rexB)
                    when (m.reg and 7) {
                        0 -> writeRm(m, readRm(m, op64) + 1, op64)
                        1 -> writeRm(m, readRm(m, op64) - 1, op64)
                        2 -> { push(rip); rip = readRm(m, is64) }
                        4 -> rip = readRm(m, is64)
                        6 -> push(readRm(m, is64))
                    }
                }
                in 0x40..0x47 -> if (!is64) regs[opcode - 0x40] = mask(regs[opcode - 0x40] + 1, false)
                in 0x48..0x4F -> if (!is64) regs[opcode - 0x48] = mask(regs[opcode - 0x48] - 1, false)
                else -> {
                    terminated = true
                    statusMessage = "Tayyor"
                }
            }
        }

        private fun evalCondition(cc: Int): Boolean = when (cc) {
            0x4 -> zf
            0x5 -> !zf
            0x2 -> cf
            0x3 -> !cf
            0x6 -> cf || zf
            0x7 -> !cf && !zf
            0xC -> sf != of
            0xD -> sf == of
            0xE -> zf || (sf != of)
            0xF -> !zf && (sf == of)
            else -> false
        }

        private fun getArg(index: Int): Long {
            return if (is64) {
                when (index) {
                    0 -> regs[1]
                    1 -> regs[2]
                    2 -> regs[8]
                    3 -> regs[9]
                    else -> mem.readU64(regs[4] + 8L + index * 8L)
                }
            } else {
                mem.readU32(regs[4] + 4L + index * 4L).toLong() and 0xFFFFFFFFL
            }
        }

        private fun cleanStdcallArgs(count: Int) {
            if (!is64 && count > 0) {
                val ret = pop()
                regs[4] += count * 4L
                push(ret)
            }
        }

        private fun handleWin32Api(fullApi: String) {
            val fn = fullApi.substringAfter('!')
            when (fn) {
                "GetStdHandle" -> {
                    regs[0] = 0x1001L
                    cleanStdcallArgs(1)
                }
                "AllocConsole" -> regs[0] = 1L
                "WriteConsoleA", "WriteFile" -> {
                    val bufPtr = getArg(1)
                    val len = getArg(2).toInt().coerceIn(0, 4096)
                    val bytes = ByteArray(len) { mem.readU8(bufPtr + it).toByte() }
                    appendConsoleText(bytes.toString(Charsets.UTF_8))
                    val writtenPtr = getArg(3)
                    if (writtenPtr != 0L) mem.writeU32(writtenPtr, len)
                    regs[0] = 1L
                    cleanStdcallArgs(5)
                }
                "WriteConsoleW" -> {
                    val bufPtr = getArg(1)
                    val chars = getArg(2).toInt().coerceIn(0, 2048)
                    val bytes = ByteArray(chars * 2) { mem.readU8(bufPtr + it).toByte() }
                    appendConsoleText(bytes.toString(Charsets.UTF_16LE))
                    regs[0] = 1L
                    cleanStdcallArgs(5)
                }
                "puts" -> {
                    appendConsoleText(mem.readAscii(getArg(0)) + "\n")
                    regs[0] = 0L
                }
                "printf" -> {
                    appendConsoleText(mem.readAscii(getArg(0)))
                    regs[0] = 1L
                }
                "MessageBoxA" -> {
                    val text = mem.readAscii(getArg(1))
                    val caption = mem.readAscii(getArg(2)).ifBlank { exeName }
                    guiAlerts.add(Win32GuiAlert(title = caption, message = text, isWindow = false))
                    regs[0] = 1L
                    cleanStdcallArgs(4)
                }
                "MessageBoxW" -> {
                    val text = mem.readUtf16Le(getArg(1))
                    val caption = mem.readUtf16Le(getArg(2)).ifBlank { exeName }
                    guiAlerts.add(Win32GuiAlert(title = caption, message = text, isWindow = false))
                    regs[0] = 1L
                    cleanStdcallArgs(4)
                }
                "CreateWindowExA" -> {
                    val className = mem.readAscii(getArg(1)).uppercase()
                    val text = mem.readAscii(getArg(2)).ifBlank { exeName }
                    val parent = getArg(8)
                    if (parent != 0L || className in listOf("BUTTON", "EDIT", "STATIC", "LISTBOX")) {
                        guiControls.add(Win32Control(className = className.ifBlank { "STATIC" }, text = text, controlId = guiControls.size + 100))
                    } else {
                        guiAlerts.add(Win32GuiAlert(title = text, message = text, isWindow = true))
                    }
                    regs[0] = 0x00020100L + guiControls.size
                    cleanStdcallArgs(12)
                }
                "CreateWindowExW" -> {
                    val className = mem.readUtf16Le(getArg(1)).uppercase()
                    val text = mem.readUtf16Le(getArg(2)).ifBlank { exeName }
                    val parent = getArg(8)
                    if (parent != 0L || className in listOf("BUTTON", "EDIT", "STATIC", "LISTBOX")) {
                        guiControls.add(Win32Control(className = className.ifBlank { "STATIC" }, text = text, controlId = guiControls.size + 100))
                    } else {
                        guiAlerts.add(Win32GuiAlert(title = text, message = text, isWindow = true))
                    }
                    regs[0] = 0x00020100L + guiControls.size
                    cleanStdcallArgs(12)
                }
                "ShowWindow", "UpdateWindow" -> {
                    regs[0] = 1L
                    cleanStdcallArgs(if (fn == "ShowWindow") 2 else 1)
                }
                "GetComputerNameA" -> {
                    val bufPtr = getArg(0)
                    mem.writeAscii(bufPtr, "WINDESK-PC")
                    val sizePtr = getArg(1)
                    if (sizePtr != 0L) mem.writeU32(sizePtr, 10)
                    regs[0] = 1L
                    cleanStdcallArgs(2)
                }
                "GetUserNameA" -> {
                    mem.writeAscii(getArg(0), "Foydalanuvchi")
                    regs[0] = 1L
                    cleanStdcallArgs(2)
                }
                "GetSystemTime" -> {
                    val stPtr = getArg(0)
                    val cal = Calendar.getInstance()
                    if (stPtr != 0L) {
                        mem.writeU8(stPtr, cal.get(Calendar.YEAR) and 0xFF)
                        mem.writeU8(stPtr + 1, (cal.get(Calendar.YEAR) ushr 8) and 0xFF)
                    }
                    cleanStdcallArgs(1)
                }
                "GetTickCount" -> regs[0] = System.currentTimeMillis() and 0xFFFFFFFFL
                "GetVersion" -> regs[0] = 0x000A0000L
                "GetModuleHandleA", "GetModuleHandleW" -> {
                    regs[0] = if (is64) 0x140000000L else 0x00400000L
                    cleanStdcallArgs(1)
                }
                "VirtualAlloc", "HeapAlloc", "malloc" -> {
                    val size = if (fn == "VirtualAlloc") getArg(1) else if (fn == "HeapAlloc") getArg(2) else getArg(0)
                    val ptr = heapCursor
                    heapCursor += ((size.coerceIn(64L, 1024 * 1024L) + 15L) and -16L)
                    regs[0] = ptr
                    if (fn == "VirtualAlloc") cleanStdcallArgs(4) else if (fn == "HeapAlloc") cleanStdcallArgs(3)
                }
                "GetProcessHeap" -> regs[0] = 0x00010000L
                "Sleep" -> cleanStdcallArgs(1)
                "ExitProcess", "exit", "_exit" -> {
                    exitCode = getArg(0).toInt()
                    terminated = true
                    statusMessage = "Tayyor"
                }
                else -> regs[0] = 0L
            }
        }

        private fun appendConsoleText(text: String) {
            text.forEach { ch ->
                if (ch == '\n') {
                    consoleLines.add(consoleLineBuffer.toString().trimEnd('\r'))
                    consoleLineBuffer.clear()
                } else if (ch != '\r') {
                    consoleLineBuffer.append(ch)
                }
            }
        }
    }
}
