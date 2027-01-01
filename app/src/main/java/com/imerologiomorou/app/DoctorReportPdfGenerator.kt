package com.imerologiomorou.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

object DoctorReportPdfGenerator {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_X = 36f
    private const val MARGIN_TOP = 38f
    private const val MARGIN_BOTTOM = 44f
    private const val CONTENT_WIDTH = PAGE_WIDTH - (MARGIN_X * 2f)

    fun generatePdfBytes(reportJson: String): ByteArray {
        val data = JSONObject(reportJson)
        val accentColor = parseColorSafe(data.optString("accentHex", "#C48B5C"), Color.parseColor("#C48B5C"))
        val accentSoft = blendWithWhite(accentColor, 0.88f)
        val pageWord = data.optString("pageWord", "Page")

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 17f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 255, 255, 255)
            textSize = 10f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val sectionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6E6560")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#241F1C")
            textSize = 10f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val cardBigPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#241F1C")
            textSize = 14f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val cardSubPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6E6560")
            textSize = 8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val thPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#3B332F")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val tdPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#241F1C")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val mutedPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#756B66")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        }
        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8A807A")
            textSize = 8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
            color = Color.parseColor("#E5DDD7")
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E8E1DC")
            strokeWidth = 0.8f
        }

        val document = PdfDocument()
        var pageNum = 0
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var y = MARGIN_TOP

        fun finishCurrentPage() {
            val p = page ?: return
            val c = canvas ?: return
            c.drawLine(MARGIN_X, PAGE_HEIGHT - 30f, PAGE_WIDTH - MARGIN_X, PAGE_HEIGHT - 30f, dividerPaint)
            c.drawText("$pageWord $pageNum", PAGE_WIDTH - MARGIN_X - 48f, PAGE_HEIGHT - 16f, footerPaint)
            document.finishPage(p)
            page = null
            canvas = null
        }

        fun startNewPage() {
            if (page != null) finishCurrentPage()
            pageNum++
            val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNum).create()
            page = document.startPage(info)
            canvas = page!!.canvas
            y = MARGIN_TOP
        }

        fun ensureSpace(needed: Float) {
            if (y + needed > PAGE_HEIGHT - MARGIN_BOTTOM) {
                startNewPage()
            }
        }

        fun buildLayout(text: String, paint: TextPaint, width: Float): StaticLayout {
            val safeW = width.toInt().coerceAtLeast(16)
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, safeW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(1.5f, 1.0f)
                .setIncludePad(false)
                .build()
        }

        fun drawLayout(c: Canvas, layout: StaticLayout, x: Float, top: Float) {
            c.save()
            c.translate(x, top)
            layout.draw(c)
            c.restore()
        }

        fun drawSectionHeader(title: String) {
            ensureSpace(34f)
            val c = canvas!!
            y += 6f
            c.drawText(title, MARGIN_X, y + 10f, sectionPaint)
            y += 15f
            fillPaint.color = accentColor
            c.drawRect(MARGIN_X, y, MARGIN_X + 36f, y + 2f, fillPaint)
            c.drawLine(MARGIN_X + 36f, y + 1f, PAGE_WIDTH - MARGIN_X, y + 1f, dividerPaint)
            y += 9f
        }

        fun drawTable(headers: JSONArray?, rows: JSONArray?, colRatios: FloatArray, emptyMsg: String) {
            if (rows == null || rows.length() == 0) {
                ensureSpace(22f)
                val emptyLayout = buildLayout(emptyMsg, mutedPaint, CONTENT_WIDTH)
                drawLayout(canvas!!, emptyLayout, MARGIN_X, y)
                y += emptyLayout.height + 10f
                return
            }

            val colWidths = FloatArray(colRatios.size) { idx -> CONTENT_WIDTH * colRatios[idx] }
            val padX = 5f
            val padY = 5f

            fun drawHeaderRow() {
                if (headers == null) return
                var maxH = 0f
                val layouts = Array(colWidths.size) { i ->
                    val txt = headers.optString(i, "")
                    val l = buildLayout(txt, thPaint, colWidths[i] - padX * 2f)
                    if (l.height > maxH) maxH = l.height.toFloat()
                    l
                }
                val rowH = maxH + padY * 2f
                ensureSpace(rowH + 18f)
                val c = canvas!!
                fillPaint.color = accentSoft
                c.drawRoundRect(RectF(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + rowH), 5f, 5f, fillPaint)
                var cx = MARGIN_X
                for (i in layouts.indices) {
                    drawLayout(c, layouts[i], cx + padX, y + padY)
                    cx += colWidths[i]
                }
                y += rowH + 2f
            }

            drawHeaderRow()

            for (r in 0 until rows.length()) {
                val rowArr = rows.optJSONArray(r) ?: continue
                var maxH = 0f
                val layouts = Array(colWidths.size) { i ->
                    val txt = rowArr.optString(i, "")
                    val l = buildLayout(txt, tdPaint, colWidths[i] - padX * 2f)
                    if (l.height > maxH) maxH = l.height.toFloat()
                    l
                }
                val rowH = maxH + padY * 2f
                if (y + rowH > PAGE_HEIGHT - MARGIN_BOTTOM) {
                    startNewPage()
                    drawHeaderRow()
                }
                val c = canvas!!
                if (r % 2 == 1) {
                    fillPaint.color = Color.parseColor("#FAF7F5")
                    c.drawRect(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + rowH, fillPaint)
                }
                var cx = MARGIN_X
                for (i in layouts.indices) {
                    drawLayout(c, layouts[i], cx + padX, y + padY)
                    cx += colWidths[i]
                }
                c.drawLine(MARGIN_X, y + rowH, PAGE_WIDTH - MARGIN_X, y + rowH, dividerPaint)
                y += rowH
            }
            y += 8f
        }

        try {
            startNewPage()

            // --- Header Banner ---
            val titleText = data.optString("title", "Doctor Report")
            val subtitleText = data.optString("subtitle", "")
            val titleLayout = buildLayout(titleText, titlePaint, CONTENT_WIDTH - 28f)
            val subLayout = buildLayout(subtitleText, subtitlePaint, CONTENT_WIDTH - 28f)
            val bannerH = 22f + titleLayout.height + 5f + subLayout.height
            val c0 = canvas!!
            fillPaint.color = accentColor
            c0.drawRoundRect(RectF(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + bannerH), 12f, 12f, fillPaint)
            drawLayout(c0, titleLayout, MARGIN_X + 14f, y + 11f)
            drawLayout(c0, subLayout, MARGIN_X + 14f, y + 11f + titleLayout.height + 5f)
            y += bannerH + 14f

            // --- Baby Profile Box (2-column grid) ---
            val babyFields = data.optJSONArray("babyFields")
            if (babyFields != null && babyFields.length() > 0) {
                drawSectionHeader(data.optString("babySectionTitle", "BABY INFO"))
                val cols = 3
                val cellW = CONTENT_WIDTH / cols
                val rowCount = (babyFields.length() + cols - 1) / cols
                val boxH = rowCount * 32f + 12f
                ensureSpace(boxH)
                val c = canvas!!
                fillPaint.color = Color.parseColor("#FAF7F5")
                c.drawRoundRect(RectF(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + boxH), 8f, 8f, fillPaint)
                c.drawRoundRect(RectF(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + boxH), 8f, 8f, strokePaint)

                for (i in 0 until babyFields.length()) {
                    val f = babyFields.optJSONObject(i) ?: continue
                    val col = i % cols
                    val row = i / cols
                    val x = MARGIN_X + col * cellW + 10f
                    val top = y + 8f + row * 32f
                    val lblL = buildLayout(f.optString("label", ""), labelPaint, cellW - 16f)
                    val valL = buildLayout(f.optString("value", "—"), valuePaint, cellW - 16f)
                    drawLayout(c, lblL, x, top)
                    drawLayout(c, valL, x, top + 12f)
                }
                y += boxH + 10f
            }

            // --- Summary Cards (2x2 grid) ---
            val summaryCards = data.optJSONArray("summaryCards")
            if (summaryCards != null && summaryCards.length() > 0) {
                drawSectionHeader(data.optString("summarySectionTitle", "PERIOD SUMMARY"))
                val gap = 10f
                val cardW = (CONTENT_WIDTH - gap) / 2f
                val cardH = 54f
                var i = 0
                while (i < summaryCards.length()) {
                    ensureSpace(cardH + gap)
                    val c = canvas!!
                    for (col in 0..1) {
                        val idx = i + col
                        if (idx >= summaryCards.length()) break
                        val card = summaryCards.optJSONObject(idx) ?: continue
                        val left = MARGIN_X + col * (cardW + gap)
                        val rect = RectF(left, y, left + cardW, y + cardH)
                        fillPaint.color = Color.WHITE
                        c.drawRoundRect(rect, 8f, 8f, fillPaint)
                        c.drawRoundRect(rect, 8f, 8f, strokePaint)

                        val lblL = buildLayout(card.optString("label", ""), labelPaint, cardW - 18f)
                        val bigL = buildLayout(card.optString("value", "—"), cardBigPaint, cardW - 18f)
                        val subL = buildLayout(card.optString("sub", ""), cardSubPaint, cardW - 18f)
                        drawLayout(c, lblL, left + 10f, y + 7f)
                        drawLayout(c, bigL, left + 10f, y + 19f)
                        drawLayout(c, subL, left + 10f, y + 38f)
                    }
                    y += cardH + gap
                    i += 2
                }
            }

            val emptyText = data.optString("emptyText", "No entries.")

            // --- Health Booklet (Medical ID & Records) ---
            val healthFields = data.optJSONArray("healthFields")
            val healthRows = data.optJSONArray("healthRows")
            if ((healthFields != null && healthFields.length() > 0) || (healthRows != null && healthRows.length() > 0)) {
                drawSectionHeader(data.optString("healthSectionTitle", "HEALTH BOOKLET"))
                if (healthFields != null && healthFields.length() > 0) {
                    val hCols = 3
                    val hCellW = CONTENT_WIDTH / hCols
                    val hRowsCount = (healthFields.length() + hCols - 1) / hCols
                    val hBoxH = hRowsCount * 32f + 12f
                    ensureSpace(hBoxH)
                    val hc = canvas!!
                    fillPaint.color = Color.parseColor("#FAF7F5")
                    hc.drawRoundRect(RectF(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + hBoxH), 8f, 8f, fillPaint)
                    hc.drawRoundRect(RectF(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + hBoxH), 8f, 8f, strokePaint)
                    for (hi in 0 until healthFields.length()) {
                        val hf = healthFields.optJSONObject(hi) ?: continue
                        val col = hi % hCols
                        val row = hi / hCols
                        val hx = MARGIN_X + col * hCellW + 10f
                        val htop = y + 8f + row * 32f
                        val lblL = buildLayout(hf.optString("label", ""), labelPaint, hCellW - 16f)
                        val valL = buildLayout(hf.optString("value", "—"), valuePaint, hCellW - 16f)
                        drawLayout(hc, lblL, hx, htop)
                        drawLayout(hc, valL, hx, htop + 12f)
                    }
                    y += hBoxH + 8f
                }
                if (healthRows != null && healthRows.length() > 0) {
                    drawTable(
                        data.optJSONArray("healthHeaders"),
                        healthRows,
                        floatArrayOf(0.18f, 0.16f, 0.38f, 0.28f),
                        emptyText
                    )
                }
            }

            val healthOnly = data.optBoolean("healthOnly", false)
            val weightRows = data.optJSONArray("weightRows")

            // --- Weight & Growth History ---
            if (!healthOnly || (weightRows != null && weightRows.length() > 0)) {
                drawSectionHeader(data.optString("weightSectionTitle", "WEIGHT & GROWTH"))
                drawTable(
                    data.optJSONArray("weightHeaders"),
                    weightRows,
                    floatArrayOf(0.20f, 0.17f, 0.16f, 0.13f, 0.34f),
                    emptyText
                )
            }

            if (!healthOnly) {
                // --- Daily Summary Table ---
                drawSectionHeader(data.optString("dailySectionTitle", "DAILY SUMMARY"))
                drawTable(
                    data.optJSONArray("dailyHeaders"),
                    data.optJSONArray("dailyRows"),
                    floatArrayOf(0.24f, 0.24f, 0.22f, 0.30f),
                    emptyText
                )

                // --- Detailed Chronological Log ---
                drawSectionHeader(data.optString("logSectionTitle", "DETAILED LOG"))
                val logNote = data.optString("logNote", "").trim()
                if (logNote.isNotEmpty()) {
                    ensureSpace(16f)
                    val noteL = buildLayout(logNote, mutedPaint, CONTENT_WIDTH)
                    drawLayout(canvas!!, noteL, MARGIN_X, y)
                    y += noteL.height + 6f
                }
                drawTable(
                    data.optJSONArray("logHeaders"),
                    data.optJSONArray("logRows"),
                    floatArrayOf(0.20f, 0.16f, 0.36f, 0.28f),
                    emptyText
                )
            }

            finishCurrentPage()

            val out = ByteArrayOutputStream()
            document.writeTo(out)
            return out.toByteArray()
        } finally {
            document.close()
        }
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int {
        return try {
            Color.parseColor(hex)
        } catch (_: Exception) {
            fallback
        }
    }

    private fun blendWithWhite(color: Int, whiteRatio: Float): Int {
        val inv = 1f - whiteRatio
        val r = (Color.red(color) * inv + 255f * whiteRatio).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * inv + 255f * whiteRatio).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * inv + 255f * whiteRatio).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
