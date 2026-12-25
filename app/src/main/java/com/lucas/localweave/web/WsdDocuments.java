package com.lucas.localweave.web;

import java.util.UUID;

/**
 * WS-Discovery 与 UPnP 的文档模板。
 * Windows 资源管理器在 SMBv1 移除后靠 WS-DISCOVERY 发现设备并做元数据交换，
 * pub:Computer 是 Windows 私有扩展，资源管理器据此把设备显示为「计算机」。
 */
public final class WsdDocuments {
    private static final String NS_SOAP = "http://www.w3.org/2003/05/soap-envelope";
    private static final String NS_WSA = "http://schemas.xmlsoap.org/ws/2004/08/addressing";
    private static final String NS_WSD = "http://schemas.xmlsoap.org/ws/2005/04/discovery";
    private static final String NS_WSDP = "http://schemas.xmlsoap.org/ws/2006/02/devprof";
    private static final String NS_PUB = "http://schemas.microsoft.com/windows/pub/2005/07";
    private static final String ANONYMOUS =
            "http://schemas.xmlsoap.org/ws/2004/08/addressing/role/anonymous";
    private static final String DISCOVERY = "urn:schemas-xmlsoap-org:ws:2005:04:discovery";
    private static final String TYPES = "wsdp:Device pub:Computer";

    private WsdDocuments() { }

    public static String newMessageId() {
        return "urn:uuid:" + UUID.randomUUID();
    }

    /** 读取报文里某个元素或标签后的文本值，取不到时返回 null。 */
    public static String elementValue(String xml, String marker) {
        if (xml == null) {
            return null;
        }
        int tag = xml.indexOf(marker);
        if (tag < 0) {
            return null;
        }
        int start = xml.indexOf('>', tag);
        if (start < 0) {
            return null;
        }
        int end = xml.indexOf('<', start + 1);
        if (end <= start + 1) {
            return null;
        }
        return xml.substring(start + 1, end).trim();
    }

    public static String hello(String endpoint, String xaddr, String messageId,
            long instanceId, long messageNumber) {
        return envelope(header(DISCOVERY, NS_WSD + "/Hello", messageId, null, instanceId, messageNumber),
                "<wsd:Hello>" + description(endpoint, xaddr) + "</wsd:Hello>");
    }

    public static String bye(String endpoint, String xaddr, String messageId,
            long instanceId, long messageNumber) {
        return envelope(header(DISCOVERY, NS_WSD + "/Bye", messageId, null, instanceId, messageNumber),
                "<wsd:Bye>" + description(endpoint, xaddr) + "</wsd:Bye>");
    }

    public static String probeMatches(String messageId, String relatesTo, String endpoint,
            String xaddr, long instanceId, long messageNumber) {
        return envelope(header(ANONYMOUS, NS_WSD + "/ProbeMatches", messageId, relatesTo,
                        instanceId, messageNumber),
                "<wsd:ProbeMatches><wsd:ProbeMatch>" + description(endpoint, xaddr)
                        + "</wsd:ProbeMatch></wsd:ProbeMatches>");
    }

    public static String resolveMatches(String messageId, String relatesTo, String endpoint,
            String xaddr, long instanceId, long messageNumber) {
        return envelope(header(ANONYMOUS, NS_WSD + "/ResolveMatches", messageId, relatesTo,
                        instanceId, messageNumber),
                "<wsd:ResolveMatches><wsd:ResolveMatch>" + description(endpoint, xaddr)
                        + "</wsd:ResolveMatch></wsd:ResolveMatches>");
    }

    /** 元数据交换的响应体，包裹设备元数据。 */
    public static String getResponse(String metadataBody, String relatesTo) {
        return envelope(header(ANONYMOUS, NS_WSD + "/GetResponse", newMessageId(), relatesTo,
                        System.currentTimeMillis(), 1),
                "<wsd:GetResponse>" + metadataBody + "</wsd:GetResponse>");
    }

    public static String deviceMetadata(String endpoint, String name, String presentationUrl) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + deviceMetadataBody(endpoint, name, presentationUrl);
    }

    static String deviceMetadataBody(String endpoint, String name, String presentationUrl) {
        return "<wsd:Metadata xmlns:wsd=\"" + NS_WSD + "\" xmlns:wsa=\"" + NS_WSA
                + "\" xmlns:wsdp=\"" + NS_WSDP + "\" xmlns:pub=\"" + NS_PUB + "\" Version=\"1\">"
                + "<wsd:ThisModel>"
                + "<wsdp:Manufacturer>LocalWeave</wsdp:Manufacturer>"
                + "<wsdp:ModelName>LocalWeave</wsdp:ModelName>"
                + "<wsdp:ModelNumber>1</wsdp:ModelNumber>"
                + "<wsdp:PresentationUrl>" + escape(presentationUrl) + "</wsdp:PresentationUrl>"
                + "<pub:Computer>" + escape(name) + "</pub:Computer>"
                + "</wsd:ThisModel>"
                + "<wsd:ThisDevice>"
                + "<wsdp:FriendlyName>" + escape(name) + "</wsdp:FriendlyName>"
                + "<wsdp:FirmwareVersion>1</wsdp:FirmwareVersion>"
                + "<wsdp:SerialNumber>" + escape(endpoint) + "</wsdp:SerialNumber>"
                + "</wsd:ThisDevice>"
                + "</wsd:Metadata>";
    }

    public static String upnpDescription(String friendlyName, String udn) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<root xmlns=\"urn:schemas-upnp-org:device-1-0\">"
                + "<specVersion><major>1</major><minor>0</minor></specVersion>"
                + "<device>"
                + "<deviceType>urn:schemas-upnp-org:device:Basic:1</deviceType>"
                + "<friendlyName>" + escape(friendlyName) + "</friendlyName>"
                + "<manufacturer>LocalWeave</manufacturer>"
                + "<modelDescription>LocalWeave file sharing</modelDescription>"
                + "<modelName>LocalWeave</modelName>"
                + "<UDN>" + escape(udn) + "</UDN>"
                + "<presentationURL>/</presentationURL>"
                + "</device>"
                + "</root>";
    }

    private static String description(String endpoint, String xaddr) {
        return "<wsa:EndpointReference><wsa:Address>" + endpoint
                + "</wsa:Address></wsa:EndpointReference>"
                + "<wsd:Types>" + TYPES + "</wsd:Types>"
                + "<wsd:XAddrs>" + escape(xaddr) + "</wsd:XAddrs>"
                + "<wsd:MetadataVersion>1</wsd:MetadataVersion>";
    }

    private static String header(String to, String action, String messageId, String relatesTo,
            long instanceId, long messageNumber) {
        StringBuilder builder = new StringBuilder(256);
        builder.append("<wsa:To>").append(to).append("</wsa:To>");
        builder.append("<wsa:Action>").append(action).append("</wsa:Action>");
        builder.append("<wsa:MessageID>").append(messageId).append("</wsa:MessageID>");
        if (relatesTo != null) {
            builder.append("<wsa:RelatesTo>").append(relatesTo).append("</wsa:RelatesTo>");
        }
        builder.append("<wsa:AppSequence InstanceId=\"").append(instanceId)
                .append("\" MessageNumber=\"").append(messageNumber).append("\"/>");
        return builder.toString();
    }

    private static String envelope(String header, String body) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<soap:Envelope xmlns:soap=\"" + NS_SOAP + "\" xmlns:wsa=\"" + NS_WSA
                + "\" xmlns:wsd=\"" + NS_WSD + "\" xmlns:wsdp=\"" + NS_WSDP
                + "\" xmlns:pub=\"" + NS_PUB + "\">"
                + "<soap:Header>" + header + "</soap:Header>"
                + "<soap:Body>" + body + "</soap:Body>"
                + "</soap:Envelope>";
    }

    private static String escape(String value) {
        return WebPaths.escapeHtml(value == null ? "" : value);
    }
}
