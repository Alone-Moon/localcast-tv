package ir.localcast.tv;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SubtitleShifter {
    private static final Pattern TIME = Pattern.compile("(\\d{2}):(\\d{2}):(\\d{2})([,.])(\\d{3})");

    public static String shift(String content, long offsetMs) {
        if (offsetMs == 0) return content;
        Matcher m = TIME.matcher(content);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            long t = Math.max(0, Long.parseLong(m.group(1)) * 3600000 + Long.parseLong(m.group(2)) * 60000
                    + Long.parseLong(m.group(3)) * 1000 + Long.parseLong(m.group(5)) + offsetMs);
            m.appendReplacement(sb, String.format(Locale.US, "%02d:%02d:%02d%s%03d",
                    t / 3600000, t % 3600000 / 60000, t % 60000 / 1000, m.group(4), t % 1000));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
