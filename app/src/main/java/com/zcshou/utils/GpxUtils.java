package com.zcshou.utils;

import com.zcshou.database.RoutePoint;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GpxUtils {
    private static final Pattern TAG_PATTERN = Pattern.compile(
            "<(trkpt|rtept|wpt)\\b([^>]*)>([\\s\\S]*?)</\\1>|<(trkpt|rtept|wpt)\\b([^>]*)/>",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern LAT_PATTERN = Pattern.compile("\\blat=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern LON_PATTERN = Pattern.compile("\\blon=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern ELE_PATTERN = Pattern.compile("<ele>([^<]+)</ele>", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_PATTERN = Pattern.compile("<name>([^<]+)</name>", Pattern.CASE_INSENSITIVE);

    private GpxUtils() {}

    public static List<RoutePoint> parseGpx(String xmlContent) {
        List<RoutePoint> points = new ArrayList<>();
        if (xmlContent == null || xmlContent.trim().isEmpty()) {
            return points;
        }
        Matcher matcher = TAG_PATTERN.matcher(xmlContent);
        while (matcher.find()) {
            String attrs = matcher.group(2) != null ? matcher.group(2) : matcher.group(5);
            String inner = matcher.group(3) != null ? matcher.group(3) : "";
            if (attrs == null) continue;

            Matcher latM = LAT_PATTERN.matcher(attrs);
            Matcher lonM = LON_PATTERN.matcher(attrs);
            if (!latM.find() || !lonM.find()) continue;

            try {
                double lat = Double.parseDouble(latM.group(1));
                double lng = Double.parseDouble(lonM.group(1));
                double alt = 55.0;
                String name = "";

                Matcher eleM = ELE_PATTERN.matcher(inner);
                if (eleM.find()) {
                    try {
                        alt = Double.parseDouble(eleM.group(1).trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
                Matcher nameM = NAME_PATTERN.matcher(inner);
                if (nameM.find()) {
                    name = nameM.group(1).trim();
                }
                points.add(new RoutePoint(lat, lng, alt, name));
            } catch (NumberFormatException ignored) {
            }
        }
        return points;
    }

    public static String generateGpx(List<RoutePoint> points, String routeName) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        String isoNow = sdf.format(new Date());
        String safeName = escapeXml(routeName != null && !routeName.isEmpty() ? routeName : "GoGoGo Route");

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"GoGoGo\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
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
