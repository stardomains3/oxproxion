package io.github.stardomains3.oxproxion

import android.content.Context
import android.graphics.Bitmap
import com.uvstudio.him.photofilterlibrary.FilterType
import com.uvstudio.him.photofilterlibrary.WatermarkPosition
import com.uvstudio.him.photofilterlibrary.applyDateStamp
import com.uvstudio.him.photofilterlibrary.applyDuotone
import com.uvstudio.him.photofilterlibrary.applyFilter
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import androidx.documentfile.provider.DocumentFile
import androidx.exifinterface.media.ExifInterface
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import androidx.core.graphics.withTranslation

@Serializable
data class ImageEditPlan(
    val steps: List<ImageEditStep> = emptyList(),
    val output: ImageEditOutput = ImageEditOutput(),
    val summary: String? = null
)

@Serializable
data class ImageEditStep(
    val name: String? = null,
    val intensity: Float? = null,
    @SerialName("shadow_color")
    val shadowColor: String? = null,
    @SerialName("highlight_color")
    val highlightColor: String? = null,
    val op: String,
    val mode: String? = null,
    val value: Double? = null,
    val width: Int? = null,
    val height: Int? = null,
    val degrees: Float? = null,
    val direction: String? = null,
    val ratio: String? = null,
    val color: String? = null,
    val background: String? = null,
    val radius: Float? = null,
    val percent: Float? = null,
    val strength: Float? = null,
    val text: String? = null,
    val position: String? = null,
    val opacity: Float? = null,
    val size: Int? = null,
    val region: String? = null,
    val bbox: List<Float>? = null,
    @SerialName("bbox_scale")
    val bboxScale: String? = null,
    val tolerance: Int? = null,
    val top: Int? = null,
    val bottom: Int? = null,
    val left: Int? = null,
    val right: Int? = null
)

@Serializable
data class ImageEditOutput(
    val format: String = "same",
    val quality: Int? = null,
    @SerialName("max_size_kb")
    val maxSizeKb: Int? = null,
    @SerialName("strip_exif")
    val stripExif: Boolean = true,
    @SerialName("filename_suffix")
    val filenameSuffix: String = "_edited",
    val filename: String? = null
)

data class ImageMetadata(
    val displayName: String,
    val baseName: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
    val orientationDegrees: Int,
    val hasExif: Boolean,
    val hasGps: Boolean,
    val cameraModel: String?,
    val dateTaken: String?
) {
    fun shortFormatLabel(): String = when (mimeType.lowercase(Locale.US)) {
        "image/jpeg", "image/jpg" -> "JPEG"
        "image/png" -> "PNG"
        "image/webp" -> "WebP"
        "image/heic" -> "HEIC"
        "image/heif" -> "HEIF"
        "image/gif" -> "GIF"
        "image/avif" -> "AVIF"
        else -> mimeType.substringAfter('/', mimeType).uppercase(Locale.US)
    }

    fun formatSize(): String = ImageEditEngine.formatBytes(fileSizeBytes)

    fun toPromptContext(): String = buildString {
        appendLine("filename: $displayName")
        appendLine("format: $mimeType (${shortFormatLabel()})")
        appendLine("dimensions: ${width}x${height} (orientation applied: ${orientationDegrees}°)")
        appendLine("file_size_bytes: $fileSizeBytes (${formatSize()})")
        appendLine("has_exif: $hasExif")
        appendLine("has_gps: $hasGps")
        if (!cameraModel.isNullOrBlank()) appendLine("camera: $cameraModel")
        if (!dateTaken.isNullOrBlank()) appendLine("date_taken: $dateTaken")
    }.trim()
}

data class ImageEditResult(
    val savedUri: Uri,
    val folderUri: Uri,
    val fileName: String,
    val mimeType: String,
    val originalWidth: Int,
    val originalHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val originalBytes: Long,
    val outputBytes: Long,
    val formatLabel: String,
    val qualityUsed: Int?,
    val exifStatus: String,
    val appliedSteps: List<String>,
    val previewBitmap: Bitmap? = null
)

/**
 * Native Android image editing engine (optimized for minSdk = 31 / targetSdk = 37).
 *
 * Parses a structured JSON edit plan produced by the utility LLM, executes the
 * requested Bitmap operations in order (with decode-time downsampling and ColorMatrix
 * coalescing), encodes to JPEG/PNG/WebP (lossy or lossless, with optional target max
 * file size), optionally strips or preserves EXIF metadata, and writes the result to
 * the app's configured SAF folder.
 */
object ImageEditEngine {

    private const val TAG = "ImageEditEngine"
    private const val MAX_OUTPUT_DIMENSION = 12000
    private const val RESULT_PREVIEW_MAX_PX = 384

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val PRESERVED_EXIF_TAGS = listOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_LENS_MAKE,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_IMAGE_DESCRIPTION,
        ExifInterface.TAG_USER_COMMENT
    )

    const val SYSTEM_PROMPT: String = $$"""
You convert natural-language image editing instructions into a strict JSON edit plan for an Android app.
Return ONLY valid JSON (no markdown, no explanation, no code fences).

Schema:
{
  "steps": [
    // Zero or more operations executed in exact order
  ],
  "output": {
    "format": "same" | "jpeg" | "png" | "webp" | "webp_lossless",
    "quality": 1-100,             // optional; default 85 (ignored for png and webp_lossless)
    "max_size_kb": null,          // optional target max file size in KB (e.g. 500 for "under 500KB")
    "strip_exif": true | false,   // default true unless user asks to keep/preserve EXIF
    "filename_suffix": "_edited", // optional suffix added to base filename
    "filename": null              // optional custom base filename (no extension) if user requests renaming
  },
  "summary": "Short human-readable summary of the edits"
}

Supported step objects:
1. {"op":"resize","mode":"short_edge"|"long_edge"|"width"|"height"|"max_dimension"|"percent"|"exact","value":NUMBER,"width":INT,"height":INT}
   - short_edge / long_edge / width / height / max_dimension: use "value" in pixels (aspect ratio preserved)
   - percent: use "value" as percentage (e.g. 50 means 50% of original width and height)
   - exact: use "width" and "height" in pixels (may stretch if ratio differs)
2. {"op":"rotate","degrees":NUMBER,"background":null} (positive = clockwise, e.g. 90, 180, 270, -90, 45; optional hex background for non-90° angles)
3. {"op":"flip","direction":"horizontal"|"vertical"}
4. {"op":"crop","mode":"center_square"|"aspect_ratio"|"margins"|"bbox","ratio":"16:9","bbox":[x1,y1,x2,y2],"bbox_scale":"pixels"|"1000"|"normalized","top":INT,"bottom":INT,"left":INT,"right":INT}
   - center_square: crops centered square
   - aspect_ratio: centered crop to ratio like "1:1", "4:3", "3:4", "4:5", "16:9", "9:16", "3:2"
   - margins: trims pixels from top/bottom/left/right
   - bbox: crops to exact [x1, y1, x2, y2] bounding box
5. {"op":"trim","tolerance":INT} (auto-crops solid-color letterbox bars or uniform margins; default tolerance 24)
6. {"op":"pad","mode":"square"|"aspect_ratio"|"margins","ratio":"4:5","background":"#FFFFFF"|"blur"|"transparent","top":INT,"bottom":INT,"left":INT,"right":INT}
   - Expands canvas without cropping; use "background":"blur" for blurred pillarbox/letterbox background
7. {"op":"border","width":INT,"color":"#FFFFFF","top":INT,"bottom":INT,"left":INT,"right":INT}
   - Uniform "width" or asymmetric top/bottom/left/right (e.g. Polaroid frame: thick bottom border)
8. {"op":"rounded_corners","percent":NUMBER,"radius":NUMBER,"background":null}
   - Prefer "percent" (1 to 50, percentage of shorter edge: 5 = subtle, 10 = medium/default, 18 = strong, 50 = circle/pill) unless user gives exact pixels in "radius".
   - NEVER use tiny pixel values like 12-24 on high-res photos unless the user specifically asked for that exact pixel number.
   - Optional "background" hex color if user wants colored corners instead of transparent.
9. {"op":"circle_crop","width":INT,"color":"#FFFFFF","background":null}
   - Circular avatar/profile crop; optional border ring ("width" > 0 and "color").
10. {"op":"watermark","text":"STRING","position":"bottom_right"|"bottom_center"|"bottom_left"|"top_right"|"top_center"|"top_left"|"center"|"tiled","bbox":[x1,y1,x2,y2],"bbox_scale":"pixels"|"1000"|"normalized","color":"#FFFFFF","opacity":0.75,"size":INT}
    - Omit "size" to auto-scale cleanly to the image dimensions. If "bbox" is given, centers/fits text inside that box.
11. {"op":"grayscale"} (black and white)
12. {"op":"sepia"}
13. {"op":"invert"} (negative)
14. {"op":"auto_enhance"} (auto-levels contrast stretch + subtle vibrancy boost)
15. {"op":"brightness","value":NUMBER} (-1.0 darker to +1.0 brighter; 0 is unchanged)
16. {"op":"contrast","value":NUMBER} (0.1 to 3.0; 1.0 is unchanged; ~1.25 = mild boost)
17. {"op":"saturation","value":NUMBER} (0.0 grayscale to 3.0 vivid; 1.0 is unchanged)
18. {"op":"warmth","value":NUMBER} (-1.0 cooler/blue to +1.0 warmer/golden; 0 is unchanged)
19. {"op":"hue","degrees":NUMBER} (-180 to +180 hue shift)
20. {"op":"tint","color":"#FF9800","strength":NUMBER} (color overlay, strength 0.05 to 1.0)
21. {"op":"sharpen","strength":NUMBER} (0.1 to 2.0; default 0.5)
22. {"op":"vignette","strength":NUMBER} (0.1 to 1.0; default 0.5)
23. {"op":"blur","radius":NUMBER,"region":null|"top"|"bottom"|"left"|"right"|"center","percent":NUMBER,"bbox":[x1,y1,x2,y2],"bbox_scale":"pixels"|"1000"|"normalized"}
    - radius 1 to 60 pixels (default 8); optional "region" + "percent" (default 25%) OR exact "bbox" to blur only that area
24. {"op":"pixelate","size":INT,"region":null|"top"|"bottom"|"left"|"right"|"center","percent":NUMBER,"bbox":[x1,y1,x2,y2],"bbox_scale":"pixels"|"1000"|"normalized"}
    - Mosaic/censor block size in pixels (omit to auto-scale); optional "region" OR exact "bbox" to pixelate only that area
25. {"op":"draw_box","mode":"outline"|"fill","bbox":[x1,y1,x2,y2],"bbox_scale":"pixels"|"1000"|"normalized","color":"#FF0000","width":INT,"opacity":1.0}
    - Draws a highlighted outline box ("outline") or solid censor/redaction rectangle ("fill") over "bbox"
    26. {"op":"erase","bbox":[x1,y1,x2,y2],"bbox_scale":"pixels"|"1000"|"normalized","region":null|"top"|"bottom"|"left"|"right"|"center","percent":NUMBER}
    - Makes the specified bounding box (or region) completely transparent (alpha = 0). Always prefer "png" or "webp" output when erasing.
27. {"op":"filter","name":"FILTER_NAME","intensity":1.0,"region":null|"top"|"bottom"|"left"|"right"|"center","percent":NUMBER,"bbox":[x1,y1,x2,y2],"bbox_scale":"pixels"|"1000"|"normalized"}
    - Applies a FilterLibrary preset (intensity 0.05 to 1.0, default 1.0). Optional "bbox" or "region" applies the filter only to that area.
    - Available FILTER_NAME values: ${FilterType.entries.joinToString(", ") { it.name.lowercase(Locale.US) }}
28. {"op":"duotone","shadow_color":"#0F172A","highlight_color":"#F43F5E","intensity":1.0,"region":null|"top"|"bottom"|"left"|"right"|"center","percent":NUMBER,"bbox":[x1,y1,x2,y2],"bbox_scale":"pixels"|"1000"|"normalized"}
    - Spotify-style duotone color mapping; optional "bbox" or "region" applies it only to that area.
29. {"op":"date_stamp","text":"'98 08 13","position":"bottom_right"|"bottom_left"|"top_right"|"top_left"|"center"}
    - Retro 1990s amber camera date stamp.


Bounding Box Rules:
- Always format "bbox" as [x1, y1, x2, y2].
- If the image is attached, visually locate objects/regions yourself when the user refers to them (e.g. "crop to the apple", "blur the license plate", "erase the sign", "apply vintage filter to the person").
- When estimating a bbox from an attached image, ALWAYS use "bbox_scale": "1000" and [x1, y1, x2, y2] = [left, top, right, bottom] (0–1000). Never use "pixels", because the attached preview may be downscaled.
- Set "bbox_scale":
  - "1000" when coordinates are on a 0–1000 normalized scale (e.g. Qwen-VL / Gemini vision models; if Gemini [ymin,xmin,ymax,xmax] is given, reorder to [x1,y1,x2,y2]).
  - "normalized" when coordinates are 0.0–1.0 floats.
  - "pixels" when coordinates are raw image pixel values.

Rules:
- Order matters: place "crop", "trim", and "resize" BEFORE "rounded_corners", "circle_crop", "border", and "watermark" so corners/frames/text aren't cropped away or distorted.
- If using transparency ("erase", "rounded_corners" without background, "circle_crop", or "transparent" pad) and the source is JPEG, prefer "png" or "webp" unless user explicitly requested JPEG.
- If the user says "keep orientation", do not add a rotate step unless they also ask to rotate.
- If the user says "keep exif" or "preserve metadata", set "strip_exif": false.
- If the user says "strip exif", "remove metadata", or doesn't mention exif, set "strip_exif": true.
- If the user asks to compress under a file size (e.g. "under 500KB", "max 1MB"), set "max_size_kb" (e.g. 500, 1024).
- If the user only wants to convert format, compress, or strip EXIF, return "steps": [].
- Clamp quality to 1..100.
- Use "webp_lossless" only when user asks for lossless webp.
- IMPORTANT: Be concise. Analyze the image once and output your JSON plan directly. Do NOT engage in lengthy deliberation. Output ONLY the JSON plan, no explanation.

"""

    fun extractMetadata(
        context: Context,
        file: File,
        sourceUri: Uri,
        intentMime: String?
    ): ImageMetadata {
        val displayName = queryDisplayName(context, sourceUri) ?: file.name
        val baseName = sanitizeBaseName(displayName.substringBeforeLast('.', displayName))

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawW = bounds.outWidth.coerceAtLeast(0)
        val rawH = bounds.outHeight.coerceAtLeast(0)
        var resolvedMime = bounds.outMimeType

        var orientationDegrees = 0
        var swapsDimensions = false
        var hasExif = false
        var hasGps = false
        var cameraModel: String? = null
        var dateTaken: String? = null

        try {
            val exif = ExifInterface(file.absolutePath)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            orientationDegrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90,
                ExifInterface.ORIENTATION_TRANSPOSE -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270,
                ExifInterface.ORIENTATION_TRANSVERSE -> 270
                else -> 0
            }
            swapsDimensions = orientationDegrees == 90 || orientationDegrees == 270

            val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()
            cameraModel = listOfNotNull(make, model)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" ")
                .ifBlank { null }

            dateTaken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.trim()
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)?.trim()

            hasGps = exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE) != null &&
                    exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE) != null

            hasExif = hasGps ||
                    cameraModel != null ||
                    dateTaken != null ||
                    exif.getAttribute(ExifInterface.TAG_F_NUMBER) != null ||
                    exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME) != null ||
                    exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH) != null ||
                    exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY) != null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read EXIF metadata", e)
        }

        var width = if (swapsDimensions) rawH else rawW
        var height = if (swapsDimensions) rawW else rawH

        // Fallback for formats BitmapFactory may not probe (e.g., AVIF on some devices)
        if (width <= 0 || height <= 0) {
            try {
                val source = ImageDecoder.createSource(file)
                var probedW = 0
                var probedH = 0
                var probedMime: String? = null
                val tiny = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    probedW = info.size.width
                    probedH = info.size.height
                    probedMime = info.mimeType
                    decoder.setTargetSize(1, 1)
                }
                tiny.recycle()
                if (probedW > 0 && probedH > 0) {
                    width = probedW
                    height = probedH
                }
                if (resolvedMime.isNullOrBlank() && !probedMime.isNullOrBlank()) {
                    resolvedMime = probedMime
                }
            } catch (e: Exception) {
                Log.w(TAG, "ImageDecoder header fallback failed", e)
            }
        }

        val finalMime = resolvedMime
            ?: intentMime?.takeIf { it.startsWith("image/") && it != "image/*" }
            ?: context.contentResolver.getType(sourceUri)?.takeIf { it.startsWith("image/") && it != "image/*" }
            ?: "image/jpeg"

        return ImageMetadata(
            displayName = displayName,
            baseName = baseName,
            mimeType = finalMime,
            width = width,
            height = height,
            fileSizeBytes = file.length(),
            orientationDegrees = orientationDegrees,
            hasExif = hasExif,
            hasGps = hasGps,
            cameraModel = cameraModel,
            dateTaken = dateTaken
        )
    }

    fun parsePlan(rawOutput: String): ImageEditPlan {
        var text = rawOutput.trim()
        // Strip <think>...</think> blocks if any reasoning model emitted them
        text = text.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "").trim()
        if (text.startsWith("</think>")) {
            text = text.substringAfter('\n', "").trim()
        }
        // Strip markdown code fences if present
        text = text.replace(Regex("^```(?:json)?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*```$"), "")
            .trim()

        // Extract outer JSON object if extra text surrounded it
        val startIdx = text.indexOf('{')
        val endIdx = text.lastIndexOf('}')
        if (startIdx == -1 || endIdx <= startIdx) {
            throw IllegalArgumentException("AI did not return a valid edit plan.")
        }
        val jsonStr = text.substring(startIdx, endIdx + 1)
        return json.decodeFromString<ImageEditPlan>(jsonStr)
    }

    fun executePlan(
        context: Context,
        sourceFile: File,
        metadata: ImageMetadata,
        plan: ImageEditPlan,
        safTreeUri: Uri,
        onStatus: (String) -> Unit = {}
    ): ImageEditResult {
        onStatus("Editing image...")

        val appliedSteps = mutableListOf<String>()
        var skipFirstStep = false

        // Optimization: if step 0 is a downscaling resize, let ImageDecoder scale during decode
        // so high-megapixel photos never allocate an unnecessary full-res ARGB_8888 buffer.
        val firstStep = plan.steps.firstOrNull()
        val firstIsResize = firstStep?.op?.trim()?.lowercase(Locale.US) == "resize"

        val source = ImageDecoder.createSource(sourceFile)
        var bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            if (firstIsResize) {
                val target = computeResizeTarget(info.size.width, info.size.height, firstStep)
                if (target != null &&
                    target.first <= info.size.width &&
                    target.second <= info.size.height &&
                    (target.first != info.size.width || target.second != info.size.height)
                ) {
                    decoder.setTargetSize(target.first, target.second)
                    appliedSteps.add(target.third)
                    skipFirstStep = true
                }
            }
        }

        var introducedTransparency = false
        var tempOut: File? = null

        try {
            // Execute steps, coalescing consecutive ColorMatrix steps into a single Bitmap pass
            val remainingSteps = if (skipFirstStep) plan.steps.drop(1) else plan.steps
            var pendingMatrix: ColorMatrix? = null
            val pendingLabels = mutableListOf<String>()

            fun flushColorMatrix() {
                val mat = pendingMatrix ?: return
                val before = bitmap
                val [next, _] = applyColorMatrix(before, mat, "")
                if (next !== before) before.recycle()
                bitmap = next
                appliedSteps.addAll(pendingLabels)
                pendingMatrix = null
                pendingLabels.clear()
            }

            for (step in remainingSteps) {
                val cmStep = buildColorMatrixForStep(step)
                if (cmStep != null) {
                    val existing = pendingMatrix
                    if (existing == null) {
                        pendingMatrix = cmStep.first
                    } else {
                        existing.postConcat(cmStep.first)
                    }
                    if (cmStep.second != null) {
                        pendingLabels.add(cmStep.second!!)
                    }
                    continue
                }

                flushColorMatrix()

                val before = bitmap
                val outcome = applyStep(bitmap, step)
                if (outcome.bitmap !== before) {
                    before.recycle()
                }
                bitmap = outcome.bitmap
                if (outcome.introducedAlpha) {
                    introducedTransparency = true
                }
                if (outcome.label != null) {
                    appliedSteps.add(outcome.label)
                }
            }
            flushColorMatrix()

            onStatus("Saving to folder...")

            val maxSizeKb = plan.output.maxSizeKb?.takeIf { it > 0 }
            val formatSpec = resolveOutputFormat(
                requested = plan.output.format,
                sourceMime = metadata.mimeType,
                needsAlpha = introducedTransparency,
                hasMaxSizeKb = maxSizeKb != null
            )

            val outTempFile = File(
                context.cacheDir,
                "image_edit_out_${System.currentTimeMillis()}.${formatSpec.extension}"
            )
            tempOut = outTempFile

            val encodeResult = encodeBitmapToFile(
                bitmap = bitmap,
                tempOut = outTempFile,
                formatSpec = formatSpec,
                requestedQuality = plan.output.quality,
                maxSizeKb = maxSizeKb
            )
            bitmap = encodeResult.finalBitmap
            if (encodeResult.stepLabel != null) {
                appliedSteps.add(encodeResult.stepLabel)
            }

            val outWidth = bitmap.width
            val outHeight = bitmap.height
            val previewBitmap = createPreviewThumbnail(bitmap)
            bitmap.recycle()

            val exifStatus = handleExif(
                sourceFile = sourceFile,
                outputFile = outTempFile,
                formatSpec = formatSpec,
                sourceHadExif = metadata.hasExif,
                stripExif = plan.output.stripExif
            )

            val outputBytes = outTempFile.length()
            val folderDoc = DocumentFile.fromTreeUri(context, safTreeUri)
                ?: throw IllegalStateException("Cannot access the selected SAF folder. Please re-select Download/oxproxion in Help.")
            if (!folderDoc.canWrite()) {
                throw IllegalStateException("Write permission lost for the SAF folder. Please re-select Download/oxproxion in Help.")
            }

            val desiredBase = plan.output.filename
                ?.takeIf { it.isNotBlank() }
                ?.let { sanitizeBaseName(it) }
                ?: sanitizeBaseName(metadata.baseName + plan.output.filenameSuffix)

            val uniqueFileName = pickUniqueFileName(
                context = context,
                safTreeUri = safTreeUri,
                folder = folderDoc,
                baseName = desiredBase,
                ext = formatSpec.extension
            )
            val createdDoc = folderDoc.createFile(formatSpec.mimeType, uniqueFileName)
                ?: throw IllegalStateException("Could not create output file in the SAF folder.")

            context.contentResolver.openOutputStream(createdDoc.uri, "w")?.use { outStream ->
                outTempFile.inputStream().use { inStream -> inStream.copyTo(outStream) }
            } ?: run {
                createdDoc.delete()
                throw IllegalStateException("Could not write to the SAF folder.")
            }

            return ImageEditResult(
                savedUri = createdDoc.uri,
                folderUri = folderDoc.uri,
                fileName = createdDoc.name ?: uniqueFileName,
                mimeType = formatSpec.mimeType,
                originalWidth = metadata.width,
                originalHeight = metadata.height,
                outputWidth = outWidth,
                outputHeight = outHeight,
                originalBytes = metadata.fileSizeBytes,
                outputBytes = outputBytes,
                formatLabel = formatSpec.label,
                qualityUsed = encodeResult.qualityUsed,
                exifStatus = exifStatus,
                appliedSteps = appliedSteps,
                previewBitmap = previewBitmap
            )
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
            tempOut?.delete()
        }
    }

    private data class StepOutcome(
        val bitmap: Bitmap,
        val label: String?,
        val introducedAlpha: Boolean = false
    )

    private data class EncodeResult(
        val finalBitmap: Bitmap,
        val qualityUsed: Int?,
        val stepLabel: String?
    )

    private data class FormatSpec(
        val compressFormat: Bitmap.CompressFormat,
        val mimeType: String,
        val extension: String,
        val label: String,
        val usesQuality: Boolean,
        val supportsExifWrite: Boolean
    )

    private fun resolveOutputFormat(
        requested: String,
        sourceMime: String,
        needsAlpha: Boolean,
        hasMaxSizeKb: Boolean
    ): FormatSpec {
        val normalized = when (val req = requested.trim().lowercase(Locale.US)) {
            "same", "" -> when (sourceMime.lowercase(Locale.US)) {
                "image/png" -> if (hasMaxSizeKb) "webp" else "png"
                "image/webp" -> "webp"
                else -> when {
                    needsAlpha && hasMaxSizeKb -> "webp"
                    needsAlpha -> "png" // Preserve transparency (JPEG cannot store alpha)
                    else -> "jpeg"
                }
            }
            "jpg" -> "jpeg"
            else -> req
        }
        return when (normalized) {
            "png" -> FormatSpec(
                compressFormat = Bitmap.CompressFormat.PNG,
                mimeType = "image/png",
                extension = "png",
                label = "PNG",
                usesQuality = false,
                supportsExifWrite = false
            )
            "webp_lossless" -> FormatSpec(
                compressFormat = Bitmap.CompressFormat.WEBP_LOSSLESS,
                mimeType = "image/webp",
                extension = "webp",
                label = "WebP (Lossless)",
                usesQuality = false,
                supportsExifWrite = true
            )
            "webp" -> FormatSpec(
                compressFormat = Bitmap.CompressFormat.WEBP_LOSSY,
                mimeType = "image/webp",
                extension = "webp",
                label = "WebP",
                usesQuality = true,
                supportsExifWrite = true
            )
            else -> FormatSpec(
                compressFormat = Bitmap.CompressFormat.JPEG,
                mimeType = "image/jpeg",
                extension = "jpg",
                label = "JPEG",
                usesQuality = true,
                supportsExifWrite = true
            )
        }
    }

    private fun encodeBitmapToFile(
        bitmap: Bitmap,
        tempOut: File,
        formatSpec: FormatSpec,
        requestedQuality: Int?,
        maxSizeKb: Int?
    ): EncodeResult {
        if (maxSizeKb == null) {
            val qualityUsed = if (formatSpec.usesQuality) {
                (requestedQuality ?: 85).coerceIn(1, 100)
            } else {
                null
            }
            FileOutputStream(tempOut).use { fos ->
                val ok = bitmap.compress(formatSpec.compressFormat, qualityUsed ?: 100, fos)
                if (!ok) {
                    throw IllegalStateException("Failed to encode output image as ${formatSpec.label}.")
                }
            }
            return EncodeResult(bitmap, qualityUsed, null)
        }

        val targetBytes = maxSizeKb * 1024L
        var currentBitmap = bitmap
        val baos = ByteArrayOutputStream()

        fun compressToBytes(bmp: Bitmap, q: Int): ByteArray {
            baos.reset()
            val ok = bmp.compress(formatSpec.compressFormat, q, baos)
            if (!ok) throw IllegalStateException("Failed to encode output image as ${formatSpec.label}.")
            return baos.toByteArray()
        }

        if (!formatSpec.usesQuality) {
            // Lossless format (PNG / WebP Lossless): downscale iteratively until under target
            var bytes = compressToBytes(currentBitmap, 100)
            var attempts = 0
            while (bytes.size > targetBytes && attempts < 4 && min(currentBitmap.width, currentBitmap.height) > 64) {
                val ratio = sqrt(targetBytes.toDouble() / bytes.size.toDouble()) * 0.90
                val clamped = ratio.coerceIn(0.25, 0.85)
                val nw = (currentBitmap.width * clamped).roundToInt().coerceAtLeast(32)
                val nh = (currentBitmap.height * clamped).roundToInt().coerceAtLeast(32)
                val scaled = currentBitmap.scale(nw, nh, filter = true)
                if (scaled !== currentBitmap) currentBitmap.recycle()
                currentBitmap = scaled
                bytes = compressToBytes(currentBitmap, 100)
                attempts++
            }
            tempOut.writeBytes(bytes)
            return EncodeResult(currentBitmap, null, "Fit ≤ $maxSizeKb KB")
        }

        // Lossy format (JPEG / WebP Lossy): binary search quality, then downscale if needed
        var bestBytes: ByteArray?
        var bestQuality = (requestedQuality ?: 90).coerceIn(10, 95)

        fun searchQuality(bmp: Bitmap, highStart: Int): Pair<ByteArray?, Int> {
            val highBytes = compressToBytes(bmp, highStart)
            if (highBytes.size <= targetBytes) return highBytes to highStart

            var lo = 10
            var hi = highStart - 1
            var found: ByteArray? = null
            var foundQ = 10

            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val probe = compressToBytes(bmp, mid)
                if (probe.size <= targetBytes) {
                    found = probe
                    foundQ = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return found to foundQ
        }

        val initial = searchQuality(currentBitmap, bestQuality)
        bestBytes = initial.first
        bestQuality = initial.second

        var scaleAttempts = 0
        while (bestBytes == null && scaleAttempts < 3 && min(currentBitmap.width, currentBitmap.height) > 64) {
            val floorBytes = compressToBytes(currentBitmap, 15)
            val ratio = sqrt(targetBytes.toDouble() / floorBytes.size.toDouble()) * 0.88
            val clamped = ratio.coerceIn(0.25, 0.85)
            val nw = (currentBitmap.width * clamped).roundToInt().coerceAtLeast(32)
            val nh = (currentBitmap.height * clamped).roundToInt().coerceAtLeast(32)
            val scaled = currentBitmap.scale(nw, nh, filter = true)
            if (scaled !== currentBitmap) currentBitmap.recycle()
            currentBitmap = scaled

            val res = searchQuality(currentBitmap, 85)
            bestBytes = res.first
            bestQuality = res.second
            scaleAttempts++
        }

        val finalBytes = bestBytes ?: compressToBytes(currentBitmap, 10)
        tempOut.writeBytes(finalBytes)
        return EncodeResult(currentBitmap, bestQuality, "Fit ≤ $maxSizeKb KB")
    }

    private fun createPreviewThumbnail(bitmap: Bitmap): Bitmap? {
        return try {
            val w = bitmap.width
            val h = bitmap.height
            val largest = max(w, h)
            if (largest <= RESULT_PREVIEW_MAX_PX) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                val scale = RESULT_PREVIEW_MAX_PX.toFloat() / largest.toFloat()
                bitmap.scale(
                    (w * scale).roundToInt().coerceAtLeast(1),
                    (h * scale).roundToInt().coerceAtLeast(1),
                    filter = true
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create result preview thumbnail", e)
            null
        }
    }

    private fun handleExif(
        sourceFile: File,
        outputFile: File,
        formatSpec: FormatSpec,
        sourceHadExif: Boolean,
        stripExif: Boolean
    ): String {
        if (stripExif) {
            // Re-encoding a Bitmap naturally drops all EXIF metadata.
            return if (sourceHadExif) "EXIF stripped" else "No EXIF"
        }
        if (!formatSpec.supportsExifWrite) {
            return "EXIF not supported for ${formatSpec.label}"
        }
        if (!sourceHadExif) {
            return "No EXIF to keep"
        }
        return try {
            val srcExif = ExifInterface(sourceFile.absolutePath)
            val dstExif = ExifInterface(outputFile.absolutePath)
            var copied = 0
            for (tag in PRESERVED_EXIF_TAGS) {
                val value = srcExif.getAttribute(tag)
                if (value != null) {
                    dstExif.setAttribute(tag, value)
                    copied++
                }
            }
            // ImageDecoder already applied pixel rotation, so orientation MUST be NORMAL.
            dstExif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString()
            )
            dstExif.saveAttributes()
            if (copied > 0) "EXIF preserved ($copied tags)" else "No EXIF to keep"
        } catch (e: Exception) {
            Log.w(TAG, "Failed to preserve EXIF", e)
            "EXIF could not be copied"
        }
    }

    /**
     * Returns a (ColorMatrix, label) if this step can be expressed purely as a ColorMatrix,
     * allowing consecutive color adjustments to coalesce into a single pass.
     */
    private fun buildColorMatrixForStep(step: ImageEditStep): Pair<ColorMatrix, String?>? {
        return when (step.op.trim().lowercase(Locale.US)) {
            "grayscale", "black_and_white", "bw", "greyscale" ->
                ColorMatrix().apply { setSaturation(0f) } to "Grayscale"

            "sepia" -> {
                val bw = ColorMatrix().apply { setSaturation(0f) }
                val sepiaTone = ColorMatrix(
                    floatArrayOf(
                        1.0f, 0f, 0f, 0f, 0f,
                        0f, 0.90f, 0f, 0f, 0f,
                        0f, 0f, 0.70f, 0f, 0f,
                        0f, 0f, 0f, 1.0f, 0f
                    )
                )
                bw.postConcat(sepiaTone)
                bw to "Sepia"
            }

            "invert", "negative" -> ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            ) to "Invert"

            "brightness" -> {
                val rawValue = step.value?.toFloat() ?: 0f
                val normalized = (if (abs(rawValue) > 1.0f) rawValue / 100f else rawValue).coerceIn(-1f, 1f)
                val delta = normalized * 255f
                if (abs(delta) < 1f) return ColorMatrix() to null
                val mat = ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, delta,
                        0f, 1f, 0f, 0f, delta,
                        0f, 0f, 1f, 0f, delta,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                val pct = (normalized * 100f).roundToInt()
                val sign = if (pct >= 0) "+" else ""
                mat to "Brightness $sign$pct%"
            }


            "contrast" -> {
                val c = (step.value?.toFloat() ?: 1f).coerceIn(0.1f, 3.0f)
                if (abs(c - 1f) < 0.01f) return ColorMatrix() to null
                val t = (1f - c) * 128f
                val mat = ColorMatrix(
                    floatArrayOf(
                        c, 0f, 0f, 0f, t,
                        0f, c, 0f, 0f, t,
                        0f, 0f, c, 0f, t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                mat to "Contrast ${String.format(Locale.US, "%.2f", c)}×"
            }

            "saturation" -> {
                val s = (step.value?.toFloat() ?: 1f).coerceIn(0f, 3.0f)
                if (abs(s - 1f) < 0.01f) return ColorMatrix() to null
                ColorMatrix().apply { setSaturation(s) } to "Saturation ${(s * 100f).roundToInt()}%"
            }

            "warmth", "temperature" -> {
                val rawValue = step.value?.toFloat() ?: 0f
                val w = (if (abs(rawValue) > 1.0f) rawValue / 100f else rawValue).coerceIn(-1f, 1f)
                if (abs(w) < 0.01f) return ColorMatrix() to null
                val mat = ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, w * 35f,
                        0f, 1f, 0f, 0f, w * 8f,
                        0f, 0f, 1f, 0f, -w * 35f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                val label = if (w > 0f) "Warmth +${(w * 100f).roundToInt()}%" else "Cool ${(w * 100f).roundToInt()}%"
                mat to label
            }

            "hue" -> {
                val rawDeg = (step.degrees ?: step.value?.toFloat() ?: 0f) % 360f
                if (abs(rawDeg) < 0.5f) return ColorMatrix() to null
                val rad = rawDeg * PI / 180.0
                val cosVal = cos(rad).toFloat()
                val sinVal = sin(rad).toFloat()
                val lumR = 0.213f
                val lumG = 0.715f
                val lumB = 0.072f
                val mat = ColorMatrix(
                    floatArrayOf(
                        lumR + cosVal * (1f - lumR) + sinVal * (-lumR),
                        lumG + cosVal * (-lumG) + sinVal * (-lumG),
                        lumB + cosVal * (-lumB) + sinVal * (1f - lumB),
                        0f, 0f,
                        lumR + cosVal * (-lumR) + sinVal * 0.143f,
                        lumG + cosVal * (1f - lumG) + sinVal * 0.140f,
                        lumB + cosVal * (-lumB) + sinVal * (-0.283f),
                        0f, 0f,
                        lumR + cosVal * (-lumR) + sinVal * (-(1f - lumR)),
                        lumG + cosVal * (-lumG) + sinVal * lumG,
                        lumB + cosVal * (1f - lumB) + sinVal * lumB,
                        0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                val degInt = rawDeg.roundToInt()
                val sign = if (degInt >= 0) "+" else ""
                mat to "Hue $sign$degInt°"
            }

            else -> null
        }
    }

    private fun applyStep(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        return when (step.op.trim().lowercase(Locale.US)) {
            "resize" -> applyResize(bitmap, step)
            "rotate" -> applyRotate(bitmap, step)
            "flip" -> applyFlip(bitmap, step.direction)
            "crop" -> applyCrop(bitmap, step)
            "trim", "auto_crop", "remove_bars", "crop_borders" -> applyTrim(bitmap, step.tolerance ?: 24)
            "pad", "fit", "fit_ratio", "letterbox", "pillarbox" -> applyPad(bitmap, step)
            "border", "frame" -> applyBorder(bitmap, step)
            "rounded_corners", "round_corners", "rounded", "corner_radius" -> applyRoundedCorners(bitmap, step)
            "circle_crop", "circle", "circular", "avatar" -> applyCircleCrop(bitmap, step)
            "watermark", "text", "caption", "label" -> applyWatermark(bitmap, step)
            "auto_enhance", "enhance", "auto_levels", "auto_contrast" -> applyAutoEnhance(bitmap)
            "tint", "colorize", "color_overlay" -> applyTint(bitmap, step)
            "sharpen", "unsharp", "crisp" -> applySharpen(bitmap, step.strength ?: step.value?.toFloat() ?: 0.5f)
            "vignette" -> applyVignette(bitmap, step.strength ?: step.value?.toFloat() ?: 0.5f)
            "blur" -> applyBlurStep(bitmap, step)
            "pixelate", "mosaic", "censor" -> applyPixelate(bitmap, step)
            "draw_box", "box", "highlight", "redact", "rectangle", "outline" -> applyDrawBox(bitmap, step)
            "erase", "clear", "delete", "cutout", "remove_box", "transparent" -> applyErase(bitmap, step)
            "filter", "preset", "lut" -> applyLibraryFilter(bitmap, step)
            "duotone" -> applyDuotoneStep(bitmap, step)
            "date_stamp", "datestamp", "retro_date" -> applyDateStampStep(bitmap, step)

            else -> {
                Log.w(TAG, "Ignoring unknown edit op: ${step.op}")
                StepOutcome(bitmap, null)
            }
        }
    }

    private fun computeResizeTarget(w: Int, h: Int, step: ImageEditStep): Triple<Int, Int, String>? {
        val mode = step.mode?.trim()?.lowercase(Locale.US) ?: "max_dimension"
        return when (mode) {
            "percent" -> {
                val pct = (step.value ?: step.percent?.toDouble() ?: 100.0).coerceIn(1.0, 500.0)
                val factor = pct / 100.0
                Triple(
                    (w * factor).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    (h * factor).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    "Resize ${pct.roundToInt()}%"
                )
            }
            "short_edge" -> {
                val target = (step.value ?: min(w, h).toDouble()).roundToInt().coerceIn(16, MAX_OUTPUT_DIMENSION)
                val scale = target.toDouble() / min(w, h).toDouble()
                Triple(
                    (w * scale).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    (h * scale).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    "Short edge → ${target}px"
                )
            }
            "long_edge" -> {
                val target = (step.value ?: max(w, h).toDouble()).roundToInt().coerceIn(16, MAX_OUTPUT_DIMENSION)
                val scale = target.toDouble() / max(w, h).toDouble()
                Triple(
                    (w * scale).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    (h * scale).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    "Long edge → ${target}px"
                )
            }
            "max_dimension" -> {
                val target = (step.value ?: max(w, h).toDouble()).roundToInt().coerceIn(16, MAX_OUTPUT_DIMENSION)
                if (max(w, h) <= target) return null
                val scale = target.toDouble() / max(w, h).toDouble()
                Triple(
                    (w * scale).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    (h * scale).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    "Max dim → ${target}px"
                )
            }
            "width" -> {
                val target = (step.value?.roundToInt() ?: step.width ?: w).coerceIn(16, MAX_OUTPUT_DIMENSION)
                val scale = target.toDouble() / w.toDouble()
                Triple(
                    target,
                    (h * scale).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    "Width → ${target}px"
                )
            }
            "height" -> {
                val target = (step.value?.roundToInt() ?: step.height ?: h).coerceIn(16, MAX_OUTPUT_DIMENSION)
                val scale = target.toDouble() / h.toDouble()
                Triple(
                    (w * scale).roundToInt().coerceIn(1, MAX_OUTPUT_DIMENSION),
                    target,
                    "Height → ${target}px"
                )
            }
            "exact" -> {
                val tw = (step.width ?: w).coerceIn(16, MAX_OUTPUT_DIMENSION)
                val th = (step.height ?: h).coerceIn(16, MAX_OUTPUT_DIMENSION)
                Triple(tw, th, "Resize → ${tw}×${th}")
            }
            else -> null
        }
    }

    private fun applyResize(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val w = bitmap.width
        val h = bitmap.height
        val target = computeResizeTarget(w, h, step) ?: return StepOutcome(bitmap, null)
        val [newW, newH, label] = target
        if (newW == w && newH == h) return StepOutcome(bitmap, null)
        return StepOutcome(bitmap.scale(newW, newH, filter = true), label)
    }

    private fun applyRotate(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val degrees = step.degrees ?: step.value?.toFloat() ?: 0f
        val normalized = degrees % 360f
        if (abs(normalized) < 0.01f) return StepOutcome(bitmap, null)
        val matrix = Matrix().apply { postRotate(normalized) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        val isRightAngle = abs(normalized % 90f) < 0.01f
        val degLabel = if (normalized % 1f == 0f) "${normalized.toInt()}°" else "${normalized}°"

        if (isRightAngle) {
            return StepOutcome(rotated, "Rotate $degLabel")
        }

        val bgSpec = (step.background ?: step.color)?.trim()?.lowercase(Locale.US)
        if (bgSpec.isNullOrBlank() || bgSpec == "transparent" || bgSpec == "none") {
            rotated.setHasAlpha(true)
            return StepOutcome(rotated, "Rotate $degLabel", introducedAlpha = true)
        }

        val bgColor = parseColorOrDefault(bgSpec, Color.WHITE)
        val filled = createBitmap(rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(filled)
        canvas.drawColor(bgColor)
        canvas.drawBitmap(rotated, 0f, 0f, null)
        rotated.recycle()
        return StepOutcome(filled, "Rotate $degLabel", introducedAlpha = Color.alpha(bgColor) < 255)
    }

    private fun applyFlip(bitmap: Bitmap, direction: String?): StepOutcome {
        val dir = direction?.trim()?.lowercase(Locale.US) ?: "horizontal"
        val matrix = Matrix().apply {
            if (dir == "vertical") postScale(1f, -1f) else postScale(-1f, 1f)
        }
        val flipped = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        val label = if (dir == "vertical") "Flip vertical" else "Flip horizontal"
        return StepOutcome(flipped, label)
    }

    private fun applyCrop(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val w = bitmap.width
        val h = bitmap.height
        val mode = step.mode?.trim()?.lowercase(Locale.US)
            ?: if (step.bbox != null) "bbox" else "center_square"

        if (mode == "bbox" || step.bbox != null) {
            val rect = resolveBboxRect(w, h, step.bbox, step.bboxScale)
                ?: return StepOutcome(bitmap, null)
            if (rect.left == 0 && rect.top == 0 && rect.width() == w && rect.height() == h) {
                return StepOutcome(bitmap, null)
            }
            return StepOutcome(
                Bitmap.createBitmap(bitmap, rect.left, rect.top, rect.width(), rect.height()),
                "Crop box (${rect.width()}×${rect.height()})"
            )
        }

        return when (mode) {
            "margins" -> {
                val x = (step.left ?: 0).coerceIn(0, w - 1)
                val y = (step.top ?: 0).coerceIn(0, h - 1)
                val r = (step.right ?: 0).coerceAtLeast(0)
                val b = (step.bottom ?: 0).coerceAtLeast(0)
                val nw = (w - x - r).coerceIn(1, w - x)
                val nh = (h - y - b).coerceIn(1, h - y)
                if (x == 0 && y == 0 && nw == w && nh == h) return StepOutcome(bitmap, null)
                StepOutcome(Bitmap.createBitmap(bitmap, x, y, nw, nh), "Crop margins")
            }
            "aspect_ratio" -> {
                val ratioStr = step.ratio ?: "1:1"
                val targetRatio = parseAspectRatio(ratioStr) ?: return StepOutcome(bitmap, null)
                val currentRatio = w.toDouble() / h.toDouble()
                val [cw, ch] = if (currentRatio > targetRatio) {
                    (h * targetRatio).roundToInt().coerceIn(1, w) to h
                } else {
                    w to (w / targetRatio).roundToInt().coerceIn(1, h)
                }
                if (cw == w && ch == h) return StepOutcome(bitmap, null)
                val x = ((w - cw) / 2).coerceAtLeast(0)
                val y = ((h - ch) / 2).coerceAtLeast(0)
                StepOutcome(Bitmap.createBitmap(bitmap, x, y, cw, ch), "Crop $ratioStr")
            }
            else -> {
                val side = min(w, h)
                if (side == w && side == h) return StepOutcome(bitmap, null)
                val x = (w - side) / 2
                val y = (h - side) / 2
                StepOutcome(Bitmap.createBitmap(bitmap, x, y, side, side), "Crop square")
            }
        }
    }

    /** Auto-trims solid-color letterbox bars or uniform borders on any edge. */
    private fun applyTrim(bitmap: Bitmap, rawTolerance: Int): StepOutcome {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return StepOutcome(bitmap, null)

        val tol = rawTolerance.coerceIn(0, 128)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        fun matches(c1: Int, c2: Int): Boolean {
            return abs(((c1 ushr 24) and 0xFF) - ((c2 ushr 24) and 0xFF)) <= tol &&
                    abs(((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF)) <= tol &&
                    abs(((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF)) <= tol &&
                    abs((c1 and 0xFF) - (c2 and 0xFF)) <= tol
        }

        var top = 0
        var bottom = h - 1
        var left = 0
        var right = w - 1

        // Trim top if top edge looks uniform
        val topRef = pixels[w / 2]
        if (matches(pixels[0], topRef) && matches(pixels[w - 1], topRef)) {
            while (top < bottom) {
                val rowOff = top * w
                var uniform = true
                for (x in 0 until w) {
                    if (!matches(pixels[rowOff + x], topRef)) {
                        uniform = false
                        break
                    }
                }
                if (uniform) top++ else break
            }
        }

        // Trim bottom if bottom edge looks uniform
        val botRef = pixels[(h - 1) * w + w / 2]
        if (matches(pixels[(h - 1) * w], botRef) && matches(pixels[(h - 1) * w + w - 1], botRef)) {
            while (bottom > top) {
                val rowOff = bottom * w
                var uniform = true
                for (x in 0 until w) {
                    if (!matches(pixels[rowOff + x], botRef)) {
                        uniform = false
                        break
                    }
                }
                if (uniform) bottom-- else break
            }
        }

        // Trim left if left edge looks uniform
        val leftRef = pixels[(h / 2) * w]
        if (matches(pixels[top * w], leftRef) && matches(pixels[bottom * w], leftRef)) {
            while (left < right) {
                var uniform = true
                for (y in top..bottom) {
                    if (!matches(pixels[y * w + left], leftRef)) {
                        uniform = false
                        break
                    }
                }
                if (uniform) left++ else break
            }
        }

        // Trim right if right edge looks uniform
        val rightRef = pixels[(h / 2) * w + (w - 1)]
        if (matches(pixels[top * w + (w - 1)], rightRef) && matches(pixels[bottom * w + (w - 1)], rightRef)) {
            while (right > left) {
                var uniform = true
                for (y in top..bottom) {
                    if (!matches(pixels[y * w + right], rightRef)) {
                        uniform = false
                        break
                    }
                }
                if (uniform) right-- else break
            }
        }

        val nw = right - left + 1
        val nh = bottom - top + 1
        if ((nw == w && nh == h) || nw < 8 || nh < 8) {
            return StepOutcome(bitmap, null)
        }
        return StepOutcome(Bitmap.createBitmap(bitmap, left, top, nw, nh), "Trim borders")
    }

    /** Expands canvas to an aspect ratio or margins with solid color, transparency, or blurred copy. */
    private fun applyPad(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val w = bitmap.width
        val h = bitmap.height
        val mode = step.mode?.trim()?.lowercase(Locale.US)
            ?: if (!step.ratio.isNullOrBlank()) "aspect_ratio" else "square"

        val (outW, outH, drawX, drawY, labelBase) = when (mode) {
            "margins" -> {
                val uniform = step.width ?: step.value?.roundToInt() ?: 32
                val l = (step.left ?: uniform).coerceIn(0, 2000)
                val t = (step.top ?: uniform).coerceIn(0, 2000)
                val r = (step.right ?: uniform).coerceIn(0, 2000)
                val b = (step.bottom ?: uniform).coerceIn(0, 2000)
                if (l == 0 && t == 0 && r == 0 && b == 0) return StepOutcome(bitmap, null)
                FiveTuple(
                    (w + l + r).coerceAtMost(MAX_OUTPUT_DIMENSION),
                    (h + t + b).coerceAtMost(MAX_OUTPUT_DIMENSION),
                    l, t, "Pad margins"
                )
            }
            "aspect_ratio" -> {
                val ratioStr = step.ratio ?: "1:1"
                val targetRatio = parseAspectRatio(ratioStr) ?: return StepOutcome(bitmap, null)
                val currentRatio = w.toDouble() / h.toDouble()
                val [tw, th] = if (currentRatio > targetRatio) {
                    w to (w / targetRatio).roundToInt().coerceIn(h, MAX_OUTPUT_DIMENSION)
                } else {
                    (h * targetRatio).roundToInt().coerceIn(w, MAX_OUTPUT_DIMENSION) to h
                }
                if (tw == w && th == h) return StepOutcome(bitmap, null)
                FiveTuple(tw, th, (tw - w) / 2, (th - h) / 2, "Pad $ratioStr")
            }
            else -> { // square
                val side = max(w, h).coerceAtMost(MAX_OUTPUT_DIMENSION)
                if (side == w && side == h) return StepOutcome(bitmap, null)
                FiveTuple(side, side, (side - w) / 2, (side - h) / 2, "Pad 1:1")
            }
        }

        val bgSpec = (step.background ?: step.color ?: "#FFFFFF").trim().lowercase(Locale.US)
        val out = createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        var addedAlpha = false
        val bgSuffix: String

        when (bgSpec) {
            "blur", "blurred" -> {
                // Create a scaled-to-fill blurred copy of the image as the background
                val smallScale = (400f / max(outW, outH).toFloat()).coerceIn(0.05f, 0.5f)
                val sw = (outW * smallScale).roundToInt().coerceAtLeast(16)
                val sh = (outH * smallScale).roundToInt().coerceAtLeast(16)
                val bgSmall = createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
                val bgCanvas = Canvas(bgSmall)
                // Center-crop source bitmap to fill bgSmall
                val srcRatio = w.toFloat() / h.toFloat()
                val dstRatio = sw.toFloat() / sh.toFloat()
                val srcRect = if (srcRatio > dstRatio) {
                    val cw = (h * dstRatio).roundToInt().coerceIn(1, w)
                    val cx = (w - cw) / 2
                    Rect(cx, 0, cx + cw, h)
                } else {
                    val ch = (w / dstRatio).roundToInt().coerceIn(1, h)
                    val cy = (h - ch) / 2
                    Rect(0, cy, w, cy + ch)
                }
                val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG)
                bgCanvas.drawBitmap(bitmap, srcRect, Rect(0, 0, sw, sh), filterPaint)
                val blurredSmall = boxBlurBitmap(bgSmall, (min(sw, sh) / 14).coerceIn(4, 24))
                bgSmall.recycle()
                canvas.drawBitmap(blurredSmall, null, Rect(0, 0, outW, outH), filterPaint)
                blurredSmall.recycle()
                bgSuffix = " (blur)"
            }
            "transparent", "none" -> {
                out.setHasAlpha(true)
                addedAlpha = true
                bgSuffix = " (transparent)"
            }
            else -> {
                val bgColor = parseColorOrDefault(bgSpec, Color.WHITE)
                canvas.drawColor(bgColor)
                addedAlpha = Color.alpha(bgColor) < 255
                bgSuffix = ""
            }
        }

        canvas.drawBitmap(bitmap, drawX.toFloat(), drawY.toFloat(), null)
        return StepOutcome(out, "$labelBase$bgSuffix", introducedAlpha = addedAlpha)
    }

    private data class FiveTuple(
        val outW: Int,
        val outH: Int,
        val drawX: Int,
        val drawY: Int,
        val labelBase: String
    )

    private fun applyBorder(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val uniform = step.width ?: step.value?.roundToInt()
        val t = (step.top ?: uniform ?: 16).coerceIn(0, 1000)
        val b = (step.bottom ?: uniform ?: 16).coerceIn(0, 1000)
        val l = (step.left ?: uniform ?: 16).coerceIn(0, 1000)
        val r = (step.right ?: uniform ?: 16).coerceIn(0, 1000)
        if (t == 0 && b == 0 && l == 0 && r == 0) return StepOutcome(bitmap, null)

        val borderColor = parseColorOrDefault(step.color, Color.WHITE)
        val outW = (bitmap.width + l + r).coerceAtMost(MAX_OUTPUT_DIMENSION)
        val outH = (bitmap.height + t + b).coerceAtMost(MAX_OUTPUT_DIMENSION)
        val out = createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(borderColor)
        canvas.drawBitmap(bitmap, l.toFloat(), t.toFloat(), null)
        val label = if (t == b && b == l && l == r) "Border ${t}px" else "Frame border"
        return StepOutcome(out, label, introducedAlpha = Color.alpha(borderColor) < 255)
    }

    /**
     * Rounds corners using a single-pass BitmapShader.
     * Supports percentage of shorter edge ("percent"), explicit pixel "radius", or smart
     * 10% default so high-resolution photos get clearly visible rounded corners.
     */
    private fun applyRoundedCorners(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val w = bitmap.width
        val h = bitmap.height
        val minDim = min(w, h).toFloat()
        val maxRadius = minDim / 2f

        val rawRadius = when {
            step.percent != null && step.percent > 0f -> {
                minDim * (step.percent.coerceIn(0.5f, 50f) / 100f)
            }
            step.radius != null && step.radius > 0f -> {
                // If an LLM passes a fractional ratio like 0.1 thinking 10%, convert it
                if (step.radius < 1f) minDim * step.radius else step.radius
            }
            step.value != null && step.value > 0.0 -> {
                val v = step.value.toFloat()
                if (v < 1f) minDim * v else v
            }
            else -> {
                // Smart default: 10% of the shorter edge (clearly visible at any resolution)
                (minDim * 0.10f).coerceAtLeast(8f)
            }
        }

        val r = rawRadius.coerceIn(1f, maxRadius)
        val bgSpec = (step.background ?: step.color)?.trim()?.lowercase(Locale.US)
        val bgColor = if (bgSpec.isNullOrBlank() || bgSpec == "transparent" || bgSpec == "none") {
            null
        } else {
            parseColorOrDefault(bgSpec, Color.TRANSPARENT)
        }

        val out = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val isTransparentBg = bgColor == null || Color.alpha(bgColor) < 255
        out.setHasAlpha(isTransparentBg || bitmap.hasAlpha())

        val canvas = Canvas(out)
        if (bgColor != null && bgColor != Color.TRANSPARENT) {
            canvas.drawColor(bgColor)
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, paint)

        return StepOutcome(
            bitmap = out,
            label = "Rounded corners (${r.roundToInt()}px)",
            introducedAlpha = isTransparentBg
        )
    }

    /** Crops centered square into an anti-aliased circle, with optional border ring. */
    private fun applyCircleCrop(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val side = min(bitmap.width, bitmap.height)
        val cropX = (bitmap.width - side) / 2f
        val cropY = (bitmap.height - side) / 2f

        val bgSpec = step.background?.trim()?.lowercase(Locale.US)
        val bgColor = if (bgSpec.isNullOrBlank() || bgSpec == "transparent" || bgSpec == "none") {
            null
        } else {
            parseColorOrDefault(bgSpec, Color.TRANSPARENT)
        }

        val out = createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val isTransparentBg = bgColor == null || Color.alpha(bgColor) < 255
        out.setHasAlpha(isTransparentBg || bitmap.hasAlpha())

        val canvas = Canvas(out)
        if (bgColor != null && bgColor != Color.TRANSPARENT) {
            canvas.drawColor(bgColor)
        }

        val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setTranslate(-cropX, -cropY) })
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        val cx = side / 2f
        val cy = side / 2f
        canvas.drawCircle(cx, cy, cx, paint)

        val ringWidth = (step.width ?: 0).coerceIn(0, side / 8)
        if (ringWidth > 0) {
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = ringWidth.toFloat()
                color = parseColorOrDefault(step.color, Color.WHITE)
            }
            canvas.drawCircle(cx, cy, cx - ringWidth / 2f, ringPaint)
        }

        return StepOutcome(out, "Circle crop", introducedAlpha = isTransparentBg)
    }

    /** Draws anti-aliased text watermark or caption with drop shadow for readability. */
    private fun applyWatermark(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val text = step.text?.trim().orEmpty()
        if (text.isBlank()) return StepOutcome(bitmap, null)

        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val minDim = min(w, h)

        val rawOpacity = step.opacity ?: 0.75f
        val opacity = (if (rawOpacity > 1f) rawOpacity / 100f else rawOpacity).coerceIn(0.05f, 1f)
        val alphaInt = (opacity * 255f).roundToInt().coerceIn(1, 255)
        val baseColor = parseColorOrDefault(step.color, Color.WHITE)
        val textColor = Color.argb(alphaInt, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))

        var textSizePx = step.size?.toFloat()?.coerceIn(10f, minDim * 0.4f)
            ?: (minDim * 0.045f).coerceIn(18f, 220f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = textColor
            textSize = textSizePx
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(
                textSizePx * 0.14f,
                0f,
                textSizePx * 0.06f,
                Color.argb((alphaInt * 0.75f).roundToInt(), 0, 0, 0)
            )
        }

        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            out.recycle()
            return StepOutcome(bitmap, null)
        }

        val position = step.position?.trim()?.lowercase(Locale.US) ?: "bottom_right"

        if (position == "tiled" || position == "diagonal" || position == "repeat") {
            val singleLine = lines.joinToString("  ")
            val textWidth = paint.measureText(singleLine).coerceAtLeast(1f)
            val stepX = textWidth + textSizePx * 3f
            val stepY = textSizePx * 4.5f
            val diag = sqrt(w * w + h * h)
            canvas.withTranslation(w / 2f, h / 2f) {
                rotate(-30f)
                var y = -diag / 2f
                while (y <= diag / 2f) {
                    var x = -diag / 2f
                    while (x <= diag / 2f) {
                        drawText(singleLine, x, y, paint)
                        x += stepX
                    }
                    y += stepY
                }
            }
            return StepOutcome(out, "Watermark (tiled)")
        }

        // If a bounding box is provided, fit and center the watermark text inside that box
        val bboxRect = resolveBboxRect(out.width, out.height, step.bbox, step.bboxScale)
        if (bboxRect != null) {
            val boxW = bboxRect.width().toFloat()
            val boxH = bboxRect.height().toFloat()
            val maxLineW = lines.maxOf { paint.measureText(it) }
            if (maxLineW > boxW * 0.92f && maxLineW > 0f) {
                textSizePx *= (boxW * 0.92f) / maxLineW
                paint.textSize = textSizePx
            }
            val fmBox = paint.fontMetrics
            val lhBox = (fmBox.descent - fmBox.ascent) * 1.15f
            val totalHBox = lhBox * lines.size
            if (totalHBox > boxH * 0.92f && totalHBox > 0f) {
                textSizePx *= (boxH * 0.92f) / totalHBox
                paint.textSize = textSizePx
            }
            val fmFinal = paint.fontMetrics
            val lhFinal = (fmFinal.descent - fmFinal.ascent) * 1.15f
            val totalHFinal = lhFinal * lines.size
            paint.textAlign = Paint.Align.CENTER
            val anchorX = bboxRect.left + boxW / 2f
            val startY = bboxRect.top + (boxH - totalHFinal) / 2f - fmFinal.ascent
            lines.forEachIndexed { idx, line ->
                canvas.drawText(line, anchorX, startY + idx * lhFinal, paint)
            }
            return StepOutcome(out, "Watermark (box)")
        }

        // Fit longest line within 90% of image width
        val maxLineW = lines.maxOf { paint.measureText(it) }
        if (maxLineW > w * 0.90f && maxLineW > 0f) {
            textSizePx *= (w * 0.90f) / maxLineW
            paint.textSize = textSizePx
        }

        val fm = paint.fontMetrics
        val lineHeight = (fm.descent - fm.ascent) * 1.15f
        val totalTextHeight = lineHeight * lines.size
        val margin = (minDim * 0.035f).coerceIn(12f, 120f)

        val align = when {
            position.contains("left") -> Paint.Align.LEFT
            position.contains("right") -> Paint.Align.RIGHT
            else -> Paint.Align.CENTER
        }
        paint.textAlign = align

        val anchorX = when (align) {
            Paint.Align.LEFT -> margin
            Paint.Align.RIGHT -> w - margin
            else -> w / 2f
        }

        val startY = when {
            position.startsWith("top") -> margin - fm.ascent
            position == "center" -> (h - totalTextHeight) / 2f - fm.ascent
            else -> h - margin - totalTextHeight - fm.ascent
        }

        lines.forEachIndexed { idx, line ->
            canvas.drawText(line, anchorX, startY + idx * lineHeight, paint)
        }

        return StepOutcome(out, "Watermark")
    }

    /** Auto-levels histogram contrast stretch (1st–99th percentile) + mild vibrancy boost. */
    private fun applyAutoEnhance(bitmap: Bitmap): StepOutcome {
        val w = bitmap.width
        val h = bitmap.height
        val count = w * h
        val pixels = IntArray(count)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val hist = IntArray(256)
        var opaqueCount = 0
        for (i in 0 until count) {
            val p = pixels[i]
            if (((p ushr 24) and 0xFF) == 0) continue
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val luma = ((r * 54 + g * 183 + b * 19) ushr 8).coerceIn(0, 255)
            hist[luma]++
            opaqueCount++
        }
        if (opaqueCount < 16) return StepOutcome(bitmap, null)

        val lowThreshold = (opaqueCount * 0.01).toInt()
        val highThreshold = (opaqueCount * 0.99).toInt()

        var acc = 0
        var low = 0
        var high = 255
        var foundLow = false
        for (v in 0..255) {
            acc += hist[v]
            if (!foundLow && acc >= lowThreshold) {
                low = v
                foundLow = true
            }
            if (acc >= highThreshold) {
                high = v
                break
            }
        }

        // Gentle 80% blend toward full range to avoid harsh clipping
        val effLow = low * 0.80f
        val effHigh = 255f - (255f - high) * 0.80f
        val range = (effHigh - effLow).coerceAtLeast(16f)
        val scale = 255f / range

        val lut = IntArray(256) { v ->
            ((v - effLow) * scale).roundToInt().coerceIn(0, 255)
        }

        for (i in 0 until count) {
            val p = pixels[i]
            val a = p and 0xFF000000.toInt()
            if (a == 0) continue
            val r = lut[(p ushr 16) and 0xFF]
            val g = lut[(p ushr 8) and 0xFF]
            val b = lut[p and 0xFF]
            // Mild 12% saturation boost for natural vibrancy
            val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val r2 = (luma + (r - luma) * 1.12f).roundToInt().coerceIn(0, 255)
            val g2 = (luma + (g - luma) * 1.12f).roundToInt().coerceIn(0, 255)
            val b2 = (luma + (b - luma) * 1.12f).roundToInt().coerceIn(0, 255)
            pixels[i] = a or (r2 shl 16) or (g2 shl 8) or b2
        }

        val out = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(bitmap.hasAlpha())
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return StepOutcome(out, "Auto-enhance")
    }

    /** Applies a color overlay tint while respecting existing alpha (SRC_ATOP). */
    private fun applyTint(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val baseColor = parseColorOrDefault(step.color, "#FF9800".toColorInt())
        val strength = (step.strength ?: step.value?.toFloat() ?: 0.30f).coerceIn(0.05f, 1.0f)
        val alpha = (strength * 255f).roundToInt().coerceIn(1, 255)
        val tintColor = Color.argb(alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))

        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val paint = Paint().apply {
            color = tintColor
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
        }
        canvas.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), paint)
        return StepOutcome(out, "Tint ${(strength * 100f).roundToInt()}%")
    }

    /** Fast 3×3 unsharp-mask sharpen preserving alpha channel. */
    private fun applySharpen(bitmap: Bitmap, rawStrength: Float): StepOutcome {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3) return StepOutcome(bitmap, null)

        val strength = rawStrength.coerceIn(0.1f, 2.0f)
        val amount = strength * 1.4f
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)

        // Copy border pixels untouched
        System.arraycopy(src, 0, dst, 0, w)
        System.arraycopy(src, (h - 1) * w, dst, (h - 1) * w, w)

        for (y in 1 until h - 1) {
            val row = y * w
            dst[row] = src[row]
            dst[row + w - 1] = src[row + w - 1]
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = src[idx]
                val up = src[idx - w]
                val dn = src[idx + w]
                val lf = src[idx - 1]
                val rt = src[idx + 1]

                val cR = (c ushr 16) and 0xFF
                val cG = (c ushr 8) and 0xFF
                val cB = c and 0xFF

                val avgR = (((up ushr 16) and 0xFF) + ((dn ushr 16) and 0xFF) + ((lf ushr 16) and 0xFF) + ((rt ushr 16) and 0xFF)) * 0.25f
                val avgG = (((up ushr 8) and 0xFF) + ((dn ushr 8) and 0xFF) + ((lf ushr 8) and 0xFF) + ((rt ushr 8) and 0xFF)) * 0.25f
                val avgB = ((up and 0xFF) + (dn and 0xFF) + (lf and 0xFF) + (rt and 0xFF)) * 0.25f

                val oR = (cR + amount * (cR - avgR)).roundToInt().coerceIn(0, 255)
                val oG = (cG + amount * (cG - avgG)).roundToInt().coerceIn(0, 255)
                val oB = (cB + amount * (cB - avgB)).roundToInt().coerceIn(0, 255)

                dst[idx] = (c and 0xFF000000.toInt()) or (oR shl 16) or (oG shl 8) or oB
            }
        }

        val out = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(bitmap.hasAlpha())
        out.setPixels(dst, 0, w, 0, 0, w, h)
        return StepOutcome(out, "Sharpen")
    }

    private fun applyColorMatrix(
        bitmap: Bitmap,
        matrix: ColorMatrix,
        label: String
    ): Pair<Bitmap, String> {
        val out = createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(bitmap.hasAlpha())
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        return out to label
    }

    /** Applies radial vignette using SRC_ATOP so transparent corners stay transparent. */
    private fun applyVignette(bitmap: Bitmap, rawStrength: Float): StepOutcome {
        val strength = rawStrength.coerceIn(0.1f, 1.0f)
        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val cx = out.width / 2f
        val cy = out.height / 2f
        val radius = max(cx, cy) * 1.15f
        val alpha = (strength * 210f).roundToInt().coerceIn(0, 255)
        val gradient = RadialGradient(
            cx, cy, radius,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(alpha, 0, 0, 0)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = gradient
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
        }
        canvas.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), paint)
        return StepOutcome(out, "Vignette")
    }

    private fun applyBlurStep(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val radius = (step.radius ?: step.value?.toFloat() ?: 8f).roundToInt().coerceIn(1, 60)
        val regionRect = resolveRegionRect(bitmap.width, bitmap.height, step)
            ?: return StepOutcome(boxBlurBitmap(bitmap, radius), "Blur (${radius}px)")

        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val sub = Bitmap.createBitmap(
            bitmap,
            regionRect.left,
            regionRect.top,
            regionRect.width(),
            regionRect.height()
        )
        val blurred = boxBlurBitmap(sub, radius)
        sub.recycle()
        Canvas(out).drawBitmap(blurred, regionRect.left.toFloat(), regionRect.top.toFloat(), null)
        blurred.recycle()
        val areaLabel = if (step.bbox != null) "box" else step.region.orEmpty()
        return StepOutcome(out, "Blur $areaLabel (${radius}px)")
    }

    private fun applyPixelate(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val w = bitmap.width
        val h = bitmap.height
        val minDim = min(w, h)
        if (minDim < 4) return StepOutcome(bitmap, null)

        val regionRect = resolveRegionRect(w, h, step)
        val targetMinDim = if (regionRect != null) min(regionRect.width(), regionRect.height()) else minDim
        val defaultBlock = if (regionRect != null) {
            (targetMinDim / 12).coerceIn(6, 48)
        } else {
            (minDim / 40).coerceIn(8, 64)
        }
        val blockSize = (step.size ?: step.value?.roundToInt() ?: defaultBlock)
            .coerceIn(2, max(2, targetMinDim / 2))

        fun pixelateBitmap(src: Bitmap): Bitmap {
            val sw = (src.width / blockSize).coerceAtLeast(1)
            val sh = (src.height / blockSize).coerceAtLeast(1)
            val tiny = src.scale(sw, sh, filter = true)
            val pixelated = tiny.scale(src.width, src.height, filter = false)
            if (tiny !== src) tiny.recycle()
            return pixelated
        }

        if (regionRect == null) {
            return StepOutcome(pixelateBitmap(bitmap), "Pixelate (${blockSize}px)")
        }

        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val sub = Bitmap.createBitmap(
            bitmap,
            regionRect.left,
            regionRect.top,
            regionRect.width(),
            regionRect.height()
        )
        val pixelated = pixelateBitmap(sub)
        sub.recycle()
        Canvas(out).drawBitmap(pixelated, regionRect.left.toFloat(), regionRect.top.toFloat(), null)
        pixelated.recycle()
        val areaLabel = if (step.bbox != null) "box" else step.region.orEmpty()
        return StepOutcome(out, "Pixelate $areaLabel (${blockSize}px)")
    }

    /** Draws an outline highlight box or solid redaction/censor rectangle over a bounding box. */
    private fun applyDrawBox(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val rect = resolveRegionRect(bitmap.width, bitmap.height, step)
            ?: return StepOutcome(bitmap, null)

        val opLower = step.op.trim().lowercase(Locale.US)
        val mode = step.mode?.trim()?.lowercase(Locale.US)
            ?: if (opLower == "redact") "fill" else "outline"
        val isFill = mode == "fill" || mode == "redact" || mode == "solid"
        val rawColor = step.color?.trim()?.lowercase(Locale.US)
        if (isFill && (rawColor == "transparent" || rawColor == "none")) {
            return applyErase(bitmap, step)
        }


        val defaultColor = if (isFill) Color.BLACK else Color.RED
        val baseColor = parseColorOrDefault(step.color, defaultColor)
        val rawOpacity = step.opacity ?: 1.0f
        val opacity = (if (rawOpacity > 1f) rawOpacity / 100f else rawOpacity).coerceIn(0.05f, 1f)
        val alphaInt = (opacity * 255f).roundToInt().coerceIn(1, 255)
        val drawColor = Color.argb(alphaInt, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))

        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = drawColor
            if (isFill) {
                style = Paint.Style.FILL
            } else {
                style = Paint.Style.STROKE
                strokeWidth = (step.width?.toFloat()
                    ?: (min(bitmap.width, bitmap.height) * 0.008f).coerceIn(3f, 24f))
                    .coerceIn(1f, 100f)
            }
        }
        canvas.drawRect(RectF(rect), paint)
        return StepOutcome(out, if (isFill) "Redact box" else "Highlight box")
    }
    /** Clears a bounding box or region to full transparency (alpha = 0). */
    private fun applyErase(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val rect = resolveRegionRect(bitmap.width, bitmap.height, step)
            ?: return StepOutcome(bitmap, null)

        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        out.setHasAlpha(true)
        val canvas = Canvas(out)
        val clearPaint = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        canvas.drawRect(RectF(rect), clearPaint)
        val areaLabel = if (step.bbox != null) "box" else step.region.orEmpty()
        return StepOutcome(out, "Erase $areaLabel", introducedAlpha = true)
    }

    /** Applies a FilterLibrary preset to the full image or to a specific bounding box / region. */
    private fun applyLibraryFilter(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val rawName = (step.name ?: step.mode)?.trim().orEmpty()
        if (rawName.isBlank()) return StepOutcome(bitmap, null)

        val normalized = rawName.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
        val filterType = FilterType.entries.firstOrNull { entry ->
            entry.name.lowercase(Locale.US).replace("_", "") == normalized
        } ?: run {
            Log.w(TAG, "Unknown FilterLibrary preset: $rawName")
            return StepOutcome(bitmap, null)
        }

        val rawIntensity = step.intensity ?: step.strength ?: step.value?.toFloat() ?: 1.0f
        val intensity = (if (rawIntensity > 1f) rawIntensity / 100f else rawIntensity).coerceIn(0.05f, 1.0f)
        val prettyName = filterType.name.lowercase(Locale.US)
            .split('_')
            .joinToString(" ") { it.replaceFirstChar { c -> c.uppercaseChar() } }

        val regionRect = resolveRegionRect(bitmap.width, bitmap.height, step)
        if (regionRect == null) {
            val filtered = bitmap.applyFilter(filterType, intensity = intensity)
            return StepOutcome(filtered, "Filter: $prettyName")
        }

        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val sub = Bitmap.createBitmap(
            bitmap,
            regionRect.left,
            regionRect.top,
            regionRect.width(),
            regionRect.height()
        )
        val filteredSub = sub.applyFilter(filterType, intensity = intensity)
        sub.recycle()
        Canvas(out).drawBitmap(filteredSub, regionRect.left.toFloat(), regionRect.top.toFloat(), null)
        filteredSub.recycle()
        val areaLabel = if (step.bbox != null) "box" else step.region.orEmpty()
        return StepOutcome(out, "Filter $areaLabel: $prettyName")
    }

    /** Applies a FilterLibrary duotone effect to the full image or a bounding box / region. */
    private fun applyDuotoneStep(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val shadow = parseColorOrDefault(step.shadowColor ?: step.background, Color.rgb(15, 23, 42))
        val highlight = parseColorOrDefault(step.highlightColor ?: step.color, Color.rgb(244, 63, 94))
        val rawIntensity = step.intensity ?: step.strength ?: step.value?.toFloat() ?: 1.0f
        val intensity = (if (rawIntensity > 1f) rawIntensity / 100f else rawIntensity).coerceIn(0.05f, 1.0f)

        val regionRect = resolveRegionRect(bitmap.width, bitmap.height, step)
        if (regionRect == null) {
            val duo = bitmap.applyDuotone(shadowColor = shadow, highlightColor = highlight, intensity = intensity)
            return StepOutcome(duo, "Duotone")
        }

        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val sub = Bitmap.createBitmap(
            bitmap,
            regionRect.left,
            regionRect.top,
            regionRect.width(),
            regionRect.height()
        )
        val duoSub = sub.applyDuotone(shadowColor = shadow, highlightColor = highlight, intensity = intensity)
        sub.recycle()
        Canvas(out).drawBitmap(duoSub, regionRect.left.toFloat(), regionRect.top.toFloat(), null)
        duoSub.recycle()
        val areaLabel = if (step.bbox != null) "box" else step.region.orEmpty()
        return StepOutcome(out, "Duotone ($areaLabel)")
    }

    /** Applies a retro 1990s amber camera date stamp via FilterLibrary. */
    private fun applyDateStampStep(bitmap: Bitmap, step: ImageEditStep): StepOutcome {
        val text = step.text?.trim().orEmpty()
        if (text.isBlank()) return StepOutcome(bitmap, null)
        val pos = when (step.position?.trim()?.lowercase(Locale.US)) {
            "top_left" -> WatermarkPosition.TOP_LEFT
            "top_right" -> WatermarkPosition.TOP_RIGHT
            "bottom_left" -> WatermarkPosition.BOTTOM_LEFT
            "center" -> WatermarkPosition.CENTER
            else -> WatermarkPosition.BOTTOM_RIGHT
        }
        val stamped = bitmap.applyDateStamp(text, position = pos)
        return StepOutcome(stamped, "Date stamp")
    }


    private fun resolveBboxRect(w: Int, h: Int, bbox: List<Float>?, bboxScale: String?): Rect? {
        if (bbox == null || bbox.size < 4) return null
        val rawX1 = bbox[0]
        val rawY1 = bbox[1]
        val rawX2 = bbox[2]
        val rawY2 = bbox[3]

        val scaleMode = bboxScale?.trim()?.lowercase(Locale.US)
        val maxVal = max(max(rawX1, rawX2), max(rawY1, rawY2))

        val [x1, y1, x2, y2] = when {
            scaleMode == "normalized" || (scaleMode == null && maxVal <= 1.0f) -> {
                floatArrayOf(rawX1 * w, rawY1 * h, rawX2 * w, rawY2 * h)
            }
            scaleMode == "1000" -> {
                floatArrayOf(rawX1 * w / 1000f, rawY1 * h / 1000f, rawX2 * w / 1000f, rawY2 * h / 1000f)
            }
            else -> {
                floatArrayOf(rawX1, rawY1, rawX2, rawY2)
            }
        }

        val left = min(x1, x2).roundToInt().coerceIn(0, w - 1)
        val top = min(y1, y2).roundToInt().coerceIn(0, h - 1)
        val right = max(x1, x2).roundToInt().coerceIn(left + 1, w)
        val bottom = max(y1, y2).roundToInt().coerceIn(top + 1, h)
        if (right <= left || bottom <= top) return null
        return Rect(left, top, right, bottom)
    }

    private fun resolveRegionRect(w: Int, h: Int, step: ImageEditStep): Rect? {
        resolveBboxRect(w, h, step.bbox, step.bboxScale)?.let { return it }

        val r = step.region?.trim()?.lowercase(Locale.US) ?: return null
        if (r.isBlank() || r == "full" || r == "all") return null
        val frac = ((step.percent ?: 25f).coerceIn(5f, 90f)) / 100f
        return when (r) {
            "top" -> Rect(0, 0, w, (h * frac).roundToInt().coerceIn(1, h))
            "bottom" -> {
                val bh = (h * frac).roundToInt().coerceIn(1, h)
                Rect(0, h - bh, w, h)
            }
            "left" -> Rect(0, 0, (w * frac).roundToInt().coerceIn(1, w), h)
            "right" -> {
                val rw = (w * frac).roundToInt().coerceIn(1, w)
                Rect(w - rw, 0, w, h)
            }
            "center" -> {
                val cw = (w * frac).roundToInt().coerceIn(1, w)
                val ch = (h * frac).roundToInt().coerceIn(1, h)
                val x = (w - cw) / 2
                val y = (h - ch) / 2
                Rect(x, y, x + cw, y + ch)
            }
            else -> null
        }
    }

    /**
     * Fast separable box blur (2 passes approximate Gaussian).
     * Automatically downsamples 2× for large radii on large bitmaps for 4× speed and 75% less RAM.
     */
    private fun boxBlurBitmap(bitmap: Bitmap, radius: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val minDim = min(w, h)
        if (minDim < 4) return bitmap.copy(Bitmap.Config.ARGB_8888, true)

        if (radius >= 12 && minDim >= 600) {
            val halfW = (w / 2).coerceAtLeast(4)
            val halfH = (h / 2).coerceAtLeast(4)
            val scaledDown = bitmap.scale(halfW, halfH, filter = true)
            val blurredHalf = boxBlurBitmapDirect(scaledDown, (radius / 2).coerceAtLeast(1))
            if (scaledDown !== bitmap) scaledDown.recycle()
            val upscaled = blurredHalf.scale(w, h, filter = true)
            blurredHalf.recycle()
            return upscaled
        }

        return boxBlurBitmapDirect(bitmap, radius)
    }

    private fun boxBlurBitmapDirect(bitmap: Bitmap, radius: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val maxR = (min(w, h) / 4).coerceAtLeast(1)
        val effectiveRadius = radius.coerceIn(1, maxR)
        val src = IntArray(w * h)
        val tmp = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)

        repeat(2) {
            boxBlurHorizontal(src, tmp, w, h, effectiveRadius)
            boxBlurVertical(tmp, src, w, h, effectiveRadius)
        }

        val out = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(bitmap.hasAlpha())
        out.setPixels(src, 0, w, 0, 0, w, h)
        return out
    }

    private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = r * 2 + 1
        val hasInterior = w > div
        val interiorEnd = w - r - 1

        for (y in 0 until h) {
            val rowOffset = y * w
            var sumA = 0
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (i in -r..r) {
                val p = src[rowOffset + i.coerceIn(0, w - 1)]
                sumA += (p ushr 24) and 0xFF
                sumR += (p ushr 16) and 0xFF
                sumG += (p ushr 8) and 0xFF
                sumB += p and 0xFF
            }

            if (hasInterior) {
                // Left edge
                for (x in 0 until r) {
                    dst[rowOffset + x] =
                        ((sumA / div) shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val pOut = src[rowOffset]
                    val pIn = src[rowOffset + x + r + 1]
                    sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                    sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    sumB += (pIn and 0xFF) - (pOut and 0xFF)
                }
                // Interior (branch-free bounds)
                for (x in r until interiorEnd) {
                    dst[rowOffset + x] =
                        ((sumA / div) shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val pOut = src[rowOffset + x - r]
                    val pIn = src[rowOffset + x + r + 1]
                    sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                    sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    sumB += (pIn and 0xFF) - (pOut and 0xFF)
                }
                // Right edge
                val lastIdx = rowOffset + w - 1
                for (x in interiorEnd until w) {
                    dst[rowOffset + x] =
                        ((sumA / div) shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val pOut = src[rowOffset + (x - r).coerceAtLeast(0)]
                    val pIn = src[lastIdx]
                    sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                    sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    sumB += (pIn and 0xFF) - (pOut and 0xFF)
                }
            } else {
                for (x in 0 until w) {
                    dst[rowOffset + x] =
                        ((sumA / div) shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val pOut = src[rowOffset + (x - r).coerceIn(0, w - 1)]
                    val pIn = src[rowOffset + (x + r + 1).coerceIn(0, w - 1)]
                    sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                    sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    sumB += (pIn and 0xFF) - (pOut and 0xFF)
                }
            }
        }
    }

    private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = r * 2 + 1
        val hasInterior = h > div
        val interiorEnd = h - r - 1

        for (x in 0 until w) {
            var sumA = 0
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (i in -r..r) {
                val p = src[i.coerceIn(0, h - 1) * w + x]
                sumA += (p ushr 24) and 0xFF
                sumR += (p ushr 16) and 0xFF
                sumG += (p ushr 8) and 0xFF
                sumB += p and 0xFF
            }

            if (hasInterior) {
                val lastCol = (h - 1) * w + x
                for (y in 0 until r) {
                    dst[y * w + x] =
                        ((sumA / div) shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val pOut = src[x]
                    val pIn = src[(y + r + 1) * w + x]
                    sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                    sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    sumB += (pIn and 0xFF) - (pOut and 0xFF)
                }
                for (y in r until interiorEnd) {
                    dst[y * w + x] =
                        ((sumA / div) shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val pOut = src[(y - r) * w + x]
                    val pIn = src[(y + r + 1) * w + x]
                    sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                    sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    sumB += (pIn and 0xFF) - (pOut and 0xFF)
                }
                for (y in interiorEnd until h) {
                    dst[y * w + x] =
                        ((sumA / div) shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val pOut = src[(y - r).coerceAtLeast(0) * w + x]
                    val pIn = src[lastCol]
                    sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                    sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    sumB += (pIn and 0xFF) - (pOut and 0xFF)
                }
            } else {
                for (y in 0 until h) {
                    dst[y * w + x] =
                        ((sumA / div) shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val pOut = src[(y - r).coerceIn(0, h - 1) * w + x]
                    val pIn = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                    sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                    sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                    sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                    sumB += (pIn and 0xFF) - (pOut and 0xFF)
                }
            }
        }
    }

    private fun parseAspectRatio(ratioStr: String): Double? {
        val parts = ratioStr.split(':', '/', 'x', 'X')
        val rw = parts.getOrNull(0)?.trim()?.toDoubleOrNull() ?: return null
        val rh = parts.getOrNull(1)?.trim()?.toDoubleOrNull() ?: return null
        if (rw <= 0.0 || rh <= 0.0) return null
        return rw / rh
    }

    private fun parseColorOrDefault(raw: String?, defaultColor: Int): Int {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return defaultColor
        if (s.equals("transparent", ignoreCase = true) || s.equals("none", ignoreCase = true)) {
            return Color.TRANSPARENT
        }
        val normalized = when {
            s.startsWith("#") && s.length == 4 -> {
                // Expand #RGB -> #RRGGBB
                "#${s[1]}${s[1]}${s[2]}${s[2]}${s[3]}${s[3]}"
            }
            s.startsWith("#") && s.length == 5 -> {
                // Expand #ARGB -> #AARRGGBB
                "#${s[1]}${s[1]}${s[2]}${s[2]}${s[3]}${s[3]}${s[4]}${s[4]}"
            }
            else -> s
        }
        return try {
            normalized.toColorInt()
        } catch (_: Exception) {
            defaultColor
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeBaseName(name: String): String {
        val cleaned = name.trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_', '.')
        return cleaned.ifBlank { "image_${System.currentTimeMillis()}" }.take(80)
    }

    /**
     * Picks a collision-safe filename using a single lightweight SAF projection query
     * instead of repeated DocumentFile.findFile() IPC scans.
     */
    private fun pickUniqueFileName(
        context: Context,
        safTreeUri: Uri,
        folder: DocumentFile,
        baseName: String,
        ext: String
    ): String {
        val existingNames = queryExistingFileNames(context, safTreeUri, folder.uri)
        if (existingNames != null) {
            val candidate = "$baseName.$ext"
            if (candidate.lowercase(Locale.US) !in existingNames) return candidate
            for (i in 2..999) {
                val next = "${baseName}_$i.$ext"
                if (next.lowercase(Locale.US) !in existingNames) return next
            }
            return "${baseName}_${System.currentTimeMillis()}.$ext"
        }

        // Fallback if cursor query fails
        val candidate = "$baseName.$ext"
        if (folder.findFile(candidate) == null) return candidate
        for (i in 2..999) {
            val next = "${baseName}_$i.$ext"
            if (folder.findFile(next) == null) return next
        }
        return "${baseName}_${System.currentTimeMillis()}.$ext"
    }

    private fun queryExistingFileNames(
        context: Context,
        treeUri: Uri,
        folderDocUri: Uri
    ): Set<String>? {
        return try {
            val docId = DocumentsContract.getDocumentId(folderDocUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val names = HashSet<String>()
            context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (idx >= 0) {
                    while (cursor.moveToNext()) {
                        cursor.getString(idx)?.let { names.add(it.lowercase(Locale.US)) }
                    }
                }
            }
            names
        } catch (_: Exception) {
            null
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
