package com.zcshou.utils;

import com.zcshou.database.RoutePoint;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

import java.io.StringReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

public final class GpxUtils {
    private GpxUtils() {}

    /**
     * Streaming SAX XML parser for GPX 1.0/1.1 (<trkpt>, <rtept>, <wpt>),
     * compatible with both Android runtime and standard JVM unit tests.
     */
    public static List<RoutePoint> parseGpx(String xmlContent) {
        List<RoutePoint> points = new ArrayList<>();
        if (xmlContent == null || xmlContent.trim().isEmpty()) {
            return points;
        }
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            SAXParser parser = factory.newSAXParser();
            parser.parse(new InputSource(new StringReader(xmlContent)), new DefaultHandler() {
                private RoutePoint currentPoint;
                private final StringBuilder textBuf = new StringBuilder();

                @Override
                public void startElement(String uri, String localName, String qName, Attributes attributes) {
                    String tag = (localName != null && !localName.isEmpty() ? localName : qName).toLowerCase(Locale.US);
                    int colon = tag.indexOf(':');
                    if (colon >= 0) tag = tag.substring(colon + 1);

                    textBuf.setLength(0);
                    if ("trkpt".equals(tag) || "rtept".equals(tag) || "wpt".equals(tag)) {
                        String latStr = attributes.getValue("lat");
                        String lonStr = attributes.getValue("lon");
                        if (latStr != null && lonStr != null) {
                            try {
                                double lat = Double.parseDouble(latStr.trim());
                                double lng = Double.parseDouble(lonStr.trim());
                                if (Double.isFinite(lat) && Double.isFinite(lng)
                                        && lat >= -90.0 && lat <= 90.0
                                        && lng >= -180.0 && lng <= 180.0) {
                                    currentPoint = new RoutePoint(lat, lng, 55.0, "");
                                }
                            } catch (NumberFormatException ignored) {
                                currentPoint = null;
                            }
                        }
                    }
                }

                @Override
                public void characters(char[] ch, int start, int length) {
                    if (currentPoint != null) {
                        textBuf.append(ch, start, length);
                    }
                }

                @Override
                public void endElement(String uri, String localName, String qName) {
                    if (currentPoint == null) return;
                    String tag = (localName != null && !localName.isEmpty() ? localName : qName).toLowerCase(Locale.US);
                    int colon = tag.indexOf(':');
                    if (colon >= 0) tag = tag.substring(colon + 1);

                    if ("ele".equals(tag)) {
                        try {
                            double alt = Double.parseDouble(textBuf.toString().trim());
                            if (Double.isFinite(alt)) {
                                currentPoint.alt = alt;
                            }
                        } catch (NumberFormatException ignored) {}
                    } else if ("name".equals(tag)) {
                        currentPoint.name = textBuf.toString().trim();
                    } else if ("trkpt".equals(tag) || "rtept".equals(tag) || "wpt".equals(tag)) {
                        points.add(currentPoint);
                        currentPoint = null;
                    }
                    textBuf.setLength(0);
                }
            });
        } catch (Exception ignored) {
            // Return whatever valid points were parsed or empty list on malformed XML
        }
        return points;
    }

    public static String generateGpx(List<RoutePoint> points, String routeName) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        String isoNow = sdf.format(new Date());
        String safeName = escapeXml(routeName != null && !routeName.isEmpty() ? routeName : "LumiLoc Route");

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"LumiLoc\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
        sb.append("  <metadata>\n");
        sb.append("    <name>").append(safeName).append("</name>\n");
        sb.append("    <time>").append(isoNow).append("</time>\n");
        sb.append("  </metadata>\n");
        sb.append("  <trk>\n");
        sb.append("    <name>").append(safeName).append("</name>\n");
        sb.append("    <trkseg>\n");
        if (points != null) {
            for (RoutePoint p : points) {
                sb.append(String.format(Locale.US, "      <trkpt lat=\"%.6f\" lon=\"%.6f\">\n", p.lat, p.lng));
                sb.append(String.format(Locale.US, "        <ele>%.1f</ele>\n", p.alt));
                if (p.name != null && !p.name.isEmpty()) {
                    sb.append("        <name>").append(escapeXml(p.name)).append("</name>\n");
                }
                sb.append("      </trkpt>\n");
            }
        }
        sb.append("    </trkseg>\n");
        sb.append("  </trk>\n");
        sb.append("</gpx>\n");
        return sb.toString();
    }

    private static String escapeXml(String value) {
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
