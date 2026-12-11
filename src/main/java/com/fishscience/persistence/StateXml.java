package com.fishscience.persistence;

import com.fishscience.model.Fish;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXParseException;

final class StateXml {
    private StateXml() { }

    static RepositoryState read(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new ErrorHandler() {
                @Override public void warning(SAXParseException ex) throws SAXParseException { throw ex; }
                @Override public void error(SAXParseException ex) throws SAXParseException { throw ex; }
                @Override public void fatalError(SAXParseException ex) throws SAXParseException { throw ex; }
            });
            Document document = builder.parse(input);
            Element root = document.getDocumentElement();
            if (!"state".equals(root.getTagName()) || root.getAttributes().getLength() != 2
                    || !"1".equals(root.getAttribute("formatVersion"))) {
                throw new IllegalArgumentException("unsupported state root or formatVersion");
            }
            String version = root.getAttribute("revision");
            if (!version.matches("0|[1-9][0-9]*")) {
                throw new IllegalArgumentException("invalid revision");
            }
            long revision = Long.parseLong(version);
            List<Element> sections = elements(root);
            if (sections.size() != 3 || !sections.get(0).getTagName().equals("fishes")
                    || !sections.get(1).getTagName().equals("comments")
                    || !sections.get(2).getTagName().equals("auditEntries")) {
                throw new IllegalArgumentException("expected fishes, comments, auditEntries sections exactly once");
            }
            List<Fish> fishes = new ArrayList<>();
            noAttributes(sections.get(0));
            for (Element fish : elements(sections.get(0))) {
                List<String> fields = fields(fish, "fish", List.of("id", "nameCn", "scientificName",
                        "family", "habitat", "maxLengthCm", "sourceRef", "description"));
                fishes.add(new Fish(fields.get(0), fields.get(1), fields.get(2), fields.get(3),
                        fields.get(4), fields.get(5).isEmpty() ? null : new BigDecimal(fields.get(5)),
                        fields.get(6), fields.get(7)));
            }
            List<StoredComment> comments = new ArrayList<>();
            noAttributes(sections.get(1));
            for (Element comment : elements(sections.get(1))) {
                List<String> fields = fields(comment, "comment", List.of("id", "fishId", "author", "role", "createdAt", "text"));
                comments.add(new StoredComment(fields.get(0), fields.get(1), fields.get(2),
                        fields.get(3), fields.get(4), fields.get(5)));
            }
            List<StoredAuditEntry> audit = new ArrayList<>();
            noAttributes(sections.get(2));
            for (Element entry : elements(sections.get(2))) {
                List<String> fields = fields(entry, "auditEntry", List.of("time", "user", "action", "detail"));
                audit.add(new StoredAuditEntry(fields.get(0), fields.get(1), fields.get(2), fields.get(3)));
            }
            return new RepositoryState(revision, fishes, comments, audit);
        } catch (Exception ex) {
            if (ex instanceof IOException io) {
                throw io;
            }
            throw new IOException("Invalid state file " + path + ": " + ex.getMessage(), ex);
        }
    }

    private static List<String> fields(Element parent, String name, List<String> names) {
        if (!parent.getTagName().equals(name)) {
            throw new IllegalArgumentException("unexpected element " + parent.getTagName());
        }
        noAttributes(parent);
        List<Element> children = elements(parent);
        if (children.size() != names.size()) {
            throw new IllegalArgumentException(name + " has missing or extra fields");
        }
        List<String> values = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            Element child = children.get(i);
            if (!child.getTagName().equals(names.get(i))) {
                throw new IllegalArgumentException("expected field " + names.get(i));
            }
            noAttributes(child);
            for (Node node = child.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node.getNodeType() != Node.TEXT_NODE && node.getNodeType() != Node.CDATA_SECTION_NODE) {
                    throw new IllegalArgumentException("field " + names.get(i) + " must contain text only");
                }
            }
            values.add(child.getTextContent());
        }
        return values;
    }

    private static void noAttributes(Element element) {
        if (element.hasAttributes()) {
            throw new IllegalArgumentException("unexpected attributes on " + element.getTagName());
        }
    }

    private static List<Element> elements(Element parent) {
        List<Element> result = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) {
                result.add(element);
            } else if (node.getNodeType() != Node.TEXT_NODE || !node.getTextContent().isBlank()) {
                throw new IllegalArgumentException("unexpected content in " + parent.getTagName());
            }
        }
        return result;
    }

    static void write(Path path, RepositoryState state) throws IOException {
        try (OutputStream output = Files.newOutputStream(path)) {
            XMLStreamWriter writer = XMLOutputFactory.newFactory().createXMLStreamWriter(output, "UTF-8");
            try {
                writer.writeStartDocument("UTF-8", "1.0");
                writer.writeStartElement("state");
                writer.writeAttribute("formatVersion", "1");
                writer.writeAttribute("revision", Long.toString(state.revision()));
                writer.writeStartElement("fishes");
                for (Fish fish : state.fishes()) {
                    writer.writeStartElement("fish");
                    field(writer, "id", fish.getId());
                    field(writer, "nameCn", fish.getNameCn());
                    field(writer, "scientificName", fish.getScientificName());
                    field(writer, "family", fish.getFamily());
                    field(writer, "habitat", fish.getHabitat());
                    field(writer, "maxLengthCm", fish.getMaxLengthCm() == null ? "" : fish.getMaxLengthCm().toString());
                    field(writer, "sourceRef", fish.getSourceRef());
                    field(writer, "description", fish.getDescription());
                    writer.writeEndElement();
                }
                writer.writeEndElement();
                writer.writeStartElement("comments");
                for (StoredComment comment : state.comments()) {
                    writer.writeStartElement("comment");
                    field(writer, "id", comment.id());
                    field(writer, "fishId", comment.fishId());
                    field(writer, "author", comment.author());
                    field(writer, "role", comment.role());
                    field(writer, "createdAt", comment.createdAt());
                    field(writer, "text", comment.text());
                    writer.writeEndElement();
                }
                writer.writeEndElement();
                writer.writeStartElement("auditEntries");
                for (StoredAuditEntry audit : state.auditEntries()) {
                    writer.writeStartElement("auditEntry");
                    field(writer, "time", audit.time());
                    field(writer, "user", audit.user());
                    field(writer, "action", audit.action());
                    field(writer, "detail", audit.detail());
                    writer.writeEndElement();
                }
                writer.writeEndElement();
                writer.writeEndElement();
                writer.writeEndDocument();
                writer.flush();
            } finally {
                writer.close();
            }
        } catch (XMLStreamException ex) {
            throw new IOException("Could not encode state XML", ex);
        }
    }

    private static void field(XMLStreamWriter writer, String name, String value) throws XMLStreamException {
        writer.writeStartElement(name);
        // XML 会归一化原始 CR；使用字符引用确保 CR、CRLF 和 LF 均无损往返。
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == '\r') {
                writer.writeCharacters(value.substring(start, i));
                writer.writeEntityRef("#13");
                start = i + 1;
            }
        }
        writer.writeCharacters(value.substring(start));
        writer.writeEndElement();
    }
}
