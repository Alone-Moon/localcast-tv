package ir.localcast.tv;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SubtitleShifter {
    // SRT / VTT: hours are optional in VTT
    private static final Pattern TIME = Pattern.compile("(?:(\\d{1,3}):)?(\\d{2}):(\\d{2})([,.])(\\d{3})");
    // ASS / SSA: "Dialogue: layer,H:MM:SS.cc,H:MM:SS.cc,..."
    private static final Pattern ASS = Pattern.compile(
            "^(Dialogue:[^,]*,)(\\d+):(\\d{2}):(\\d{2})\\.(\\d{2}),(\\d+):(\\d{2}):(\\d{2})\\.(\\d{2})(,.*)$");

    public static String shift(String content, long offsetMs) {
        if (offsetMs == 0) return content;
        String[] lines = content.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            boolean cr = line.endsWith("\r");
            if (cr) line = line.substring(0, line.length() - 1);
            Matcher a = ASS.matcher(line);
            if (a.matches()) {
                line = a.group(1) + assTime(a, 2, offsetMs) + "," + assTime(a, 6, offsetMs) + a.group(10);
            } else if (line.contains("-->")) {
                line = shiftCue(line, offsetMs);
            }
            lines[i] = cr ? line + "\r" : line;
        }
        return String.join("\n", lines);
    }

    private static String assTime(Matcher m, int g, long offsetMs) {
        long t = Math.max(0, Long.parseLong(m.group(g)) * 3600000 + Long.parseLong(m.group(g + 1)) * 60000
                + Long.parseLong(m.group(g + 2)) * 1000 + Long.parseLong(m.group(g + 3)) * 10 + offsetMs);
        return String.format(Locale.US, "%d:%02d:%02d.%02d",
                t / 3600000, t % 3600000 / 60000, t % 60000 / 1000, t % 1000 / 10);
    }

    private static String shiftCue(String line, long offsetMs) {
        Matcher m = TIME.matcher(line);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            long hours = m.group(1) == null ? 0 : Long.parseLong(m.group(1));
            long t = Math.max(0, hours * 3600000 + Long.parseLong(m.group(2)) * 60000
                    + Long.parseLong(m.group(3)) * 1000 + Long.parseLong(m.group(5)) + offsetMs);
            String out = String.format(Locale.US, "%02d:%02d%s%03d",
                    t % 3600000 / 60000, t % 60000 / 1000, m.group(4), t % 1000);
            if (m.group(1) != null || t >= 3600000) {
                out = String.format(Locale.US, "%02d:", t / 3600000) + out;
            }
            m.appendReplacement(sb, out);
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
