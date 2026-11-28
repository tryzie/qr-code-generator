package com.eventdrop.config;

import org.w3c.dom.*;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import java.io.File;

/**
 * Reads conf.xml. Every element with TYPE="CLEARTEXT" and a non-empty value is encrypted and
 * rewritten as TYPE="ENCRYPTED" on startup. TYPE="ENCRYPTED" values are decrypted at read time.
 * Elements without TYPE are non-sensitive and left alone. Empty CLEARTEXT values stay CLEARTEXT so they
 * can be filled in later.
 */
public final class ConfXMLHandler {
    public static final String CLEARTEXT = "CLEARTEXT";
    public static final String ENCRYPTED = "ENCRYPTED";

    private ConfXMLHandler() {}

    public static Document processAndEncrypt(String confPath) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        DocumentBuilder db = dbf.newDocumentBuilder();
        File file = new File(confPath);
        Document doc = db.parse(file);
        doc.getDocumentElement().normalize();

        int changed = encryptNodes(doc.getDocumentElement());
        if (changed > 0) {
            stripWhitespace(doc.getDocumentElement());
            TransformerFactory tf = TransformerFactory.newInstance();
            Transformer transformer = tf.newTransformer();
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
            transformer.transform(new DOMSource(doc), new StreamResult(file));
            System.out.println("[conf] Encrypted " + changed + " CLEARTEXT value(s) in " + file.getAbsolutePath());
        }
        return doc;
    }

    private static int encryptNodes(Element element) {
        int count = 0;
        Attr typeAttr = element.getAttributeNode("TYPE");
        if (typeAttr != null && CLEARTEXT.equalsIgnoreCase(typeAttr.getValue())) {
            String plainText = element.getTextContent().trim();
            if (!plainText.isEmpty()) {
                element.setTextContent(AESUtils.encrypt(plainText));
                typeAttr.setValue(ENCRYPTED);
                count++;
            }
        }
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element child) count += encryptNodes(child);
        }
        return count;
    }

    private static void stripWhitespace(Node node) {
        NodeList children = node.getChildNodes();
        for (int i = children.getLength() - 1; i >= 0; i--) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.TEXT_NODE && child.getTextContent().trim().isEmpty()) {
                node.removeChild(child);
            } else if (child.getNodeType() == Node.ELEMENT_NODE) {
                stripWhitespace(child);
            }
        }
    }

    /** Read a value via XPath; decrypts if TYPE=ENCRYPTED. Returns null when the node is missing. */
    public static String readValue(Document doc, String xpathExpression) {
        try {
            XPath xpath = XPathFactory.newInstance().newXPath();
            Node node = (Node) xpath.evaluate(xpathExpression, doc, XPathConstants.NODE);
            if (node == null) return null;
            String value = node.getTextContent().trim();
            if (node instanceof Element el && ENCRYPTED.equalsIgnoreCase(el.getAttribute("TYPE")) && !value.isEmpty()) {
                return AESUtils.decrypt(value);
            }
            return value;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read conf value " + xpathExpression, e);
        }
    }
}
