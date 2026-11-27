@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.compose.read.source

import kotlinx.cinterop.*
import com.compose.read.xml.*

internal actual fun sourceXPath(html: String, path: String): List<String> = memScoped {
    val bytes = html.encodeToByteArray()
    val doc = htmlReadMemory(html, bytes.size, null, "UTF-8", (HTML_PARSE_RECOVER or HTML_PARSE_NOERROR or HTML_PARSE_NOWARNING or HTML_PARSE_NONET).toInt())
        ?: error("无法解析 XPath 网页")
    val ctx = xmlXPathNewContext(doc) ?: run { xmlFreeDoc(doc); error("无法创建 XPath 上下文") }
    try {
        val value = xmlXPathEvalExpression(path.cstr.ptr.reinterpret(), ctx) ?: error("无效 XPath：$path")
        try {
            val set = value.pointed.nodesetval
            if (set == null) {
                val string = xmlXPathCastToString(value) ?: return emptyList()
                return listOf(string.reinterpret<ByteVar>().toKString()).also { xmlFree?.invoke(string) }
            }
            (0 until set.pointed.nodeNr).map { i ->
                val node = set.pointed.nodeTab!![i]!!
                if (node.pointed.type == XML_ELEMENT_NODE) {
                    val buffer = xmlBufferCreate()!!
                    try { htmlNodeDump(buffer, doc, node); xmlBufferContent(buffer)!!.reinterpret<ByteVar>().toKString() }
                    finally { xmlBufferFree(buffer) }
                } else {
                    val text = xmlNodeGetContent(node)!!
                    try { text.reinterpret<ByteVar>().toKString() } finally { xmlFree?.invoke(text) }
                }
            }
        } finally { xmlXPathFreeObject(value) }
    } finally { xmlXPathFreeContext(ctx); xmlFreeDoc(doc) }
}
