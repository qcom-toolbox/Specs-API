package com.qcomtoolbox.specsapi.internal.mac;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.EntityResolver;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads the XML property lists macOS tools print into maps, lists and strings. */
final class Plist {
    private Plist() {
    }

    static Object parse(String xml) throws Exception {
        int start = xml.indexOf("<?xml");
        if (start < 0) {
            return null;
        }
        DocumentBuilder b = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        // The file names a DTD on apple.com. Nothing here should ever go online for it.
        b.setEntityResolver(new EntityResolver() {
            @Override
            public InputSource resolveEntity(String publicId, String systemId) {
                return new InputSource(new StringReader(""));
            }
        });
        for (Node n = b.parse(new InputSource(new StringReader(xml.substring(start)))).getDocumentElement().getFirstChild();
             n != null; n = n.getNextSibling()) {
            if (n instanceof Element) {
                return value((Element) n);
            }
        }
        return null;
    }

    private static Object value(Element e) {
        String tag = e.getTagName();
        if (tag.equals("dict")) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            String key = null;
            for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element) {
                    if (((Element) n).getTagName().equals("key")) {
                        key = n.getTextContent();
                    } else {
                        m.put(key, value((Element) n));
                    }
                }
            }
            return m;
        }
        if (tag.equals("array")) {
            List<Object> l = new ArrayList<Object>();
            for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element) {
                    l.add(value((Element) n));
                }
            }
            return l;
        }
        return tag.equals("true") || tag.equals("false") ? tag : e.getTextContent().trim();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : Collections.<String, Object>emptyMap();
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object o) {
        return o instanceof List ? (List<Object>) o : Collections.emptyList();
    }

    /** First of these keys that holds text. */
    static String text(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            Object v = m.get(k);
            if (v instanceof String && ((String) v).length() > 0) {
                return (String) v;
            }
        }
        return null;
    }
}
