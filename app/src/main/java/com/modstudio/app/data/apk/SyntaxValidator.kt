package com.modstudio.app.data.apk

import kotlinx.serialization.json.Json
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

/** Kiểm tra nhanh cú pháp JSON/XML dạng text (không áp dụng cho binary XML đã biên dịch). */
object SyntaxValidator {

    /** @return null nếu hợp lệ (hoặc không phải loại cần kiểm tra), ngược lại là mô tả lỗi. */
    fun validate(fileName: String, text: String): String? =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "json" -> json(text)
            "xml" -> xml(text)
            else -> null
        }

    private fun json(text: String): String? = try {
        Json.parseToJsonElement(text.removePrefix("\uFEFF"))
        null
    } catch (e: Exception) {
        "JSON lỗi: ${e.message?.lineSequence()?.firstOrNull()}"
    }

    private fun xml(text: String): String? = try {
        val p = XmlPullParserFactory.newInstance().newPullParser()
        p.setInput(StringReader(text.removePrefix("\uFEFF")))
        while (p.next() != XmlPullParser.END_DOCUMENT) { /* duyệt hết để bắt lỗi */ }
        null
    } catch (e: XmlPullParserException) {
        "XML lỗi: ${e.message}"
    }
}
