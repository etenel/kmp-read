package com.compose.read.source

import com.fleeksoft.ksoup.Ksoup
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.xpath.XPathConstants
import javax.xml.xpath.XPathFactory
import org.w3c.dom.Node
import org.w3c.dom.NodeList
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.TextNode
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import java.io.StringWriter

internal actual fun sourceXPath(html: String, path: String): List<String> {
    val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument()
    fun convert(source: com.fleeksoft.ksoup.nodes.Node, parent: Node) {
        when (source) {
            is TextNode -> parent.appendChild(doc.createTextNode(source.getWholeText()))
            is Element -> {
                val node = doc.createElement(source.tagName()); parent.appendChild(node)
                for (attr in source.attributes()) runCatching { node.setAttribute(attr.key, attr.value) }
                source.childNodes().forEach { convert(it, node) }
            }
        }
    }
    Ksoup.parse(html).children().forEach { convert(it, doc) }
    val xpath = XPathFactory.newInstance().newXPath()
    val nodes = runCatching { xpath.evaluate(path, doc, XPathConstants.NODESET) as NodeList }.getOrNull()
        ?: return listOf(xpath.evaluate(path, doc))
    return (0 until nodes.length).map { i ->
        val node = nodes.item(i)
        if (node.nodeType != Node.ELEMENT_NODE) node.nodeValue.orEmpty() else {
            val writer = StringWriter()
            TransformerFactory.newInstance().newTransformer().apply { setOutputProperty("omit-xml-declaration", "yes") }
                .transform(DOMSource(node), StreamResult(writer)); writer.toString()
        }
    }
}
