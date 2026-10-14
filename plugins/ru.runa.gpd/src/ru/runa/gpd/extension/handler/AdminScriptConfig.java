package ru.runa.gpd.extension.handler;

import com.google.common.base.Strings;
import java.io.StringWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import org.dom4j.Document;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.dom4j.io.OutputFormat;
import org.dom4j.io.XMLWriter;
import ru.runa.gpd.Localization;
import ru.runa.gpd.util.XmlUtil;

public class AdminScriptConfig {
    public static final String XML_NS = "http://runa.ru/xml";
    public static final String XSD_LOCATION = "http://runa.ru/xml admin-script-task-handler.xsd";
    private String script;
    private String scriptName;
    private final Map<String, String> resources = new LinkedHashMap<>();

    public String getScript() {
        return script;
    }

    public void setScript(String script) {
        this.script = script;
    }

    public String getScriptName() {
        return scriptName;
    }

    public void setScriptName(String scriptName) {
        this.scriptName = scriptName;
    }

    public Map<String, String> getResources() {
        return new LinkedHashMap<>(resources);
    }

    public void setResources(Map<String, String> resources) {
        this.resources.clear();
        if (resources != null) {
            this.resources.putAll(resources);
        }
    }

    public String validate() {
        boolean hasScript = !Strings.isNullOrEmpty(script);
        boolean hasScriptName = !Strings.isNullOrEmpty(scriptName);
        if (hasScript == hasScriptName) {
            return Localization.getString("AdminScriptConfig.error.source.exclusive");
        }
        return null;
    }

    public static AdminScriptConfig fromXml(String xml) {
        AdminScriptConfig config = new AdminScriptConfig();
        if (Strings.isNullOrEmpty(xml)) {
            return config;
        }
        Document document = XmlUtil.parseWithoutValidation(xml);
        Element root = document.getRootElement();
        Element scriptEl = root.element("script");
        if (scriptEl != null) {
            config.setScript(scriptEl.getText());
        }
        Element scriptNameEl = root.element("scriptName");
        if (scriptNameEl != null) {
            config.setScriptName(scriptNameEl.getTextTrim());
        }
        Element resourcesEl = root.element("resources");
        if (resourcesEl != null) {
            @SuppressWarnings("unchecked")
            List<Element> resourceEls = resourcesEl.elements("resource");
            for (Element el : resourceEls) {
                String name = el.attributeValue("name");
                String value = el.getText();
                if (!Strings.isNullOrEmpty(name)) {
                    config.resources.put(name, value);
                }
            }
        }
        return config;
    }

    public static AdminScriptConfig fromXmlSafe(String xml) {
        try {
            return fromXml(xml);
        } catch (Exception e) {
            return new AdminScriptConfig();
        }
    }

    public String toXml() {
        try {
            Document document = DocumentHelper.createDocument();
            Element root = document.addElement("config", XML_NS);
            root.addNamespace("xsi", XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI);
            root.addAttribute("xsi:schemaLocation", XSD_LOCATION);
            if (!Strings.isNullOrEmpty(script)) {
                root.addElement("script").addCDATA(script);
            } else if (!Strings.isNullOrEmpty(scriptName)) {
                root.addElement("scriptName").setText(scriptName);
            }
            if (!resources.isEmpty()) {
                Element resourcesEl = root.addElement("resources");
                for (Map.Entry<String, String> e : resources.entrySet()) {
                    Element resourceEl = resourcesEl.addElement("resource");
                    resourceEl.addAttribute("name", e.getKey());
                    resourceEl.addCDATA(e.getValue() == null ? "" : e.getValue());
                }
            }
            OutputFormat format = OutputFormat.createPrettyPrint();
            format.setSuppressDeclaration(true);
            StringWriter writer = new StringWriter();
            XMLWriter xmlWriter = new XMLWriter(writer, format);
            xmlWriter.write(document);
            return writer.toString();
        } catch (Exception e) {
            throw new RuntimeException("Unable to generate admin script config XML", e);
        }
    }
}
