package io.github.rwx.rw3d

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

data class UnitPartSpec(
    val kind: String,
    val image: String,
    val x: Float,
    val y: Float,
    val turretIndex: Int,
    val attachedDir: Float,
    val scale: Float,
    val legImage: String = "",
    val index: Int = -1,
    val attachX: Float = 0f,
    val attachY: Float = 0f,
)

data class UnitModelSpec(
    val id: String,
    val image: String,
    val frameCount: Int,
    val scale: Float,
    val backImage: String,
    val deadImage: String,
    val parts: List<UnitPartSpec>,
    val mirrorLegs: Boolean,
)

data class VolumesHeader(
    val magic: Int,
    val firstEntryName: String,
    val firstEntryKind: String,
)

/**
 * Loads RW3D-1.4.7 assets staged under classpath `/rw3d/`:
 * - `materials/<file>` (GLSL 1.20 shaders + 4 MiB noise textures)
 * - `models.txt` (171 unit mount specs)
 * - `volumes.dat` (GZIP-compressed SOL3 3D collision envelopes)
 */
object Rw3dAssetLoader {
    const val BASE_PATH = "/rw3d/"
    const val SOL3_MAGIC = 0x534F4C33 // "SOL3"

    fun openResource(relativePath: String): InputStream {
        val normalized = relativePath.trimStart('/')
        val fullPath = "$BASE_PATH$normalized"
        return Rw3dAssetLoader::class.java.getResourceAsStream(fullPath)
            ?: throw FileNotFoundException("Missing RW3D resource: $fullPath")
    }

    fun loadMaterialText(fileName: String): String =
        openResource("materials/$fileName").use { stream ->
            stream.readBytes().toString(StandardCharsets.UTF_8)
        }

    fun loadMaterialBytes(fileName: String): ByteArray =
        openResource("materials/$fileName").use { it.readBytes() }

    fun loadModelsCatalog(): Map<String, UnitModelSpec> {
        val result = LinkedHashMap<String, UnitModelSpec>()
        openResource("models.txt").bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val spec = parseModelLine(line) ?: continue
                result[spec.id] = spec
            }
        }
        return result
    }

    fun parseModelLine(line: String): UnitModelSpec? {
        val cols = line.split('|')
        if (cols.size < 6) return null
        val id = cols[0].trim()
        if (id.isEmpty()) return null
        val image = cols[1].trim()
        val frameCount = cols[2].trim().toIntOrNull() ?: 1
        val scale = cols[3].trim().toFloatOrNull() ?: 1f
        val backImage = cols[4].trim()
        val deadImage = cols[5].trim()
        val partsRaw = if (cols.size >= 7) cols[6].trim() else ""
        val mirrorLegs = if (cols.size >= 8) cols[7].trim().equals("true", ignoreCase = true) else false
        val parts = if (partsRaw.isEmpty()) {
            emptyList()
        } else {
            partsRaw.split(';')
                .mapNotNull { parsePart(it) }
        }
        return UnitModelSpec(
            id = id,
            image = image,
            frameCount = frameCount,
            scale = scale,
            backImage = backImage,
            deadImage = deadImage,
            parts = parts,
            mirrorLegs = mirrorLegs,
        )
    }

    private fun parsePart(entry: String): UnitPartSpec? {
        val trimmed = entry.trim()
        if (trimmed.isEmpty()) return null
        val fields = trimmed.split(',')
        if (fields.size < 7) return null
        return UnitPartSpec(
            kind = fields[0].trim(),
            image = fields[1].trim(),
            x = fields[2].trim().toFloatOrNull() ?: 0f,
            y = fields[3].trim().toFloatOrNull() ?: 0f,
            turretIndex = fields[4].trim().toIntOrNull() ?: -1,
            attachedDir = fields[5].trim().toFloatOrNull() ?: 0f,
            scale = fields[6].trim().toFloatOrNull() ?: 1f,
            legImage = if (fields.size >= 8) fields[7].trim() else "",
            index = if (fields.size >= 9) fields[8].trim().toIntOrNull() ?: -1 else -1,
            attachX = if (fields.size >= 10) fields[9].trim().toFloatOrNull() ?: 0f else 0f,
            attachY = if (fields.size >= 11) fields[10].trim().toFloatOrNull() ?: 0f else 0f,
        )
    }

    fun readVolumesHeader(): VolumesHeader {
        openResource("volumes.dat").use { raw ->
            GZIPInputStream(raw, 65536).use { gz ->
                DataInputStream(BufferedInputStream(gz)).use { input ->
                    val magic = input.readInt()
                    check(magic == SOL3_MAGIC) {
                        "Invalid volumes.dat magic: 0x${magic.toString(16)} (expected SOL3 / 0x${SOL3_MAGIC.toString(16)})"
                    }
                    val firstName = input.readUTF()
                    val firstKind = if (firstName.isNotEmpty()) input.readUTF() else ""
                    return VolumesHeader(
                        magic = magic,
                        firstEntryName = firstName,
                        firstEntryKind = firstKind,
                    )
                }
            }
        }
    }
}
