package sk.testlab.cvicenie09.support;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/** Redakcia našich diagnostických súborov; externé logy Appium tým nie sú upravené. */
public final class ArtifactRedactor {
    private final List<String> secrets = new ArrayList<>();
    public ArtifactRedactor(String secret) { register(secret); }

    public synchronized void register(String secret) {
        if (secret != null && !secret.isEmpty() && !secrets.contains(secret)) secrets.add(secret);
    }

    public synchronized String text(String value) {
        if (value == null) return "";
        String safe = value;
        for (String secret : secrets) {
            safe = safe.replace(secret, "[redacted-secret]");
            String jsonEscaped = secret.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
            safe = safe.replace(jsonEscaped, "[redacted-secret]");
        }
        return safe.replaceAll("(?i)\\b[a-f0-9]{64}\\b", "[redacted-token]");
    }

    public String xml(String source) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            var document = builder.parse(new InputSource(new StringReader(source)));
            redact(document.getDocumentElement());
            TransformerFactory tf = TransformerFactory.newInstance();
            tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            StringWriter output = new StringWriter();
            tf.newTransformer().transform(new DOMSource(document), new StreamResult(output));
            return output.toString();
        } catch (Exception ex) {
            // Neuložíme pôvodný obsah, ak nemožno spoľahlivo upraviť heslové polia.
            return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><source-unavailable reason=\"redaction-failed\"/>";
        }
    }

    private void redact(Node node) {
        if (node instanceof Element element) {
            boolean secretField = "true".equalsIgnoreCase(element.getAttribute("password"))
                || element.getAttribute("resource-id").endsWith(":id/login_password");
            NamedNodeMap attributes = element.getAttributes();
            for (int i = 0; i < attributes.getLength(); i++) {
                Node attribute = attributes.item(i);
                String name = attribute.getNodeName();
                boolean isValue = name.equals("text") || name.equals("content-desc")
                    || name.equals("value") || name.equals("hint");
                attribute.setNodeValue(secretField && isValue ? "[redacted-password]" : text(attribute.getNodeValue()));
            }
        } else if (node.getNodeType() == Node.TEXT_NODE) {
            node.setNodeValue(text(node.getNodeValue()));
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) redact(child);
    }
}
