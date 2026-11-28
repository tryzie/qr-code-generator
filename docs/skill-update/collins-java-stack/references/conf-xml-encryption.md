# conf.xml Encryption Pattern

## Behaviour Contract

- Fields with `TYPE="CLEARTEXT"` → encrypted on first JAR run → rewritten to `TYPE="ENCRYPTED"`.
- Fields with `TYPE="ENCRYPTED"` → decrypted at read time, value used in-memory only.
- Fields with no `TYPE` attribute → treated as plain, non-sensitive; never encrypted.
- Encryption: **AES-256/CBC/PKCS5Padding** with a project-specific RSA-wrapped key stored in `files_storage/keys/app.key`.

---

## ConfXMLHandler — Key Methods

```java
public class ConfXMLHandler {

    private static final String CLEARTEXT = "CLEARTEXT";
    private static final String ENCRYPTED = "ENCRYPTED";

    /** Call at startup to encrypt all CLEARTEXT fields and reload values. */
    public static Document processAndEncrypt(String confPath) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        DocumentBuilder db = dbf.newDocumentBuilder();
        Document doc = db.parse(new File(confPath));
        doc.getDocumentElement().normalize();

        encryptNodes(doc.getDocumentElement());

        // Write back
        TransformerFactory tf = TransformerFactory.newInstance();
        Transformer transformer = tf.newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.transform(new DOMSource(doc), new StreamResult(new File(confPath)));

        return doc;
    }

    private static void encryptNodes(Element element) throws Exception {
        NamedNodeMap attrs = element.getAttributes();
        if (attrs != null) {
            Node typeAttr = attrs.getNamedItem("TYPE");
            if (typeAttr != null && CLEARTEXT.equalsIgnoreCase(typeAttr.getNodeValue())) {
                String plainText = element.getTextContent().trim();
                String encrypted = AESUtils.encrypt(plainText);   // your AES util
                element.setTextContent(encrypted);
                typeAttr.setNodeValue(ENCRYPTED);
            }
        }
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                encryptNodes((Element) child);
            }
        }
    }

    /** Read a value from the parsed Document; decrypts if TYPE=ENCRYPTED. */
    public static String readValue(Document doc, String xpathExpression) throws Exception {
        XPath xpath = XPathFactory.newInstance().newXPath();
        Node node = (Node) xpath.evaluate(xpathExpression, doc, XPathConstants.NODE);
        if (node == null) return null;

        String value = node.getTextContent().trim();
        Node typeAttr = node.getAttributes() != null
            ? node.getAttributes().getNamedItem("TYPE") : null;

        if (typeAttr != null && ENCRYPTED.equalsIgnoreCase(typeAttr.getNodeValue())) {
            return AESUtils.decrypt(value);
        }
        return value;
    }
}
```

## AppConfig — Bootstrap Example

```java
public class AppConfig {

    private static String dbHost, dbPort, dbName, dbUser, dbPassword;
    private static String restPort, restHost;

    public static void load(String confPath) throws Exception {
        Document doc = ConfXMLHandler.processAndEncrypt(confPath);

        dbHost     = ConfXMLHandler.readValue(doc, "//DB/HOST");
        dbPort     = ConfXMLHandler.readValue(doc, "//DB/PORT");
        dbName     = ConfXMLHandler.readValue(doc, "//DB/DATABASE_NAME");
        dbUser     = ConfXMLHandler.readValue(doc, "//DB/USERNAME");
        dbPassword = ConfXMLHandler.readValue(doc, "//DB/PASSWORD");

        restPort   = ConfXMLHandler.readValue(doc, "//UNDERTOW/PORT/@REST");
        restHost   = ConfXMLHandler.readValue(doc, "//UNDERTOW/HOST/@REST");
    }

    public static String getDbUrl() {
        return "jdbc:postgresql://" + dbHost + ":" + dbPort + "/" + dbName;
    }

    // getters ...
}
```

## AESUtils Skeleton

```java
public class AESUtils {
    private static final String ALGO = "AES/CBC/PKCS5Padding";
    private static SecretKey secretKey;   // loaded from files_storage/keys/app.key at startup

    public static String encrypt(String plainText) throws Exception {
        Cipher cipher = Cipher.getInstance(ALGO);
        byte[] iv = new byte[16];
        new SecureRandom().nextBytes(iv);
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, new IvParameterSpec(iv));
        byte[] encrypted = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
        // prepend IV to ciphertext, base64-encode the whole thing
        byte[] combined = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, combined, 0, iv.length);
        System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
        return Base64.getEncoder().encodeToString(combined);
    }

    public static String decrypt(String cipherText) throws Exception {
        byte[] combined = Base64.getDecoder().decode(cipherText);
        byte[] iv = Arrays.copyOfRange(combined, 0, 16);
        byte[] encrypted = Arrays.copyOfRange(combined, 16, combined.length);
        Cipher cipher = Cipher.getInstance(ALGO);
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new IvParameterSpec(iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }
}
```
