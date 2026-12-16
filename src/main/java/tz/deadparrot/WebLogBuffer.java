package tz.deadparrot;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.List;

final class WebLogBuffer extends AppenderBase<ILoggingEvent> {
    private static final int MAX_ENTRIES = 500;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final WebLogBuffer INSTANCE = new WebLogBuffer();

    private final ArrayDeque<String> entries = new ArrayDeque<>();
    private Logger rootLogger;

    private WebLogBuffer() {
    }

    static synchronized void attach() {
        if (INSTANCE.isStarted()) {
            return;
        }
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        INSTANCE.setContext(context);
        INSTANCE.rootLogger = context.getLogger(Logger.ROOT_LOGGER_NAME);
        INSTANCE.start();
        INSTANCE.rootLogger.addAppender(INSTANCE);
    }

    static synchronized void detach() {
        if (!INSTANCE.isStarted()) {
            return;
        }
        INSTANCE.rootLogger.detachAppender(INSTANCE);
        INSTANCE.stop();
    }

    static synchronized List<String> snapshot() {
        return List.copyOf(INSTANCE.entries);
    }

    static synchronized void clear() {
        INSTANCE.entries.clear();
    }

    @Override
    protected void append(ILoggingEvent event) {
        synchronized (WebLogBuffer.class) {
            String loggerName = event.getLoggerName();
            String simpleName = loggerName.substring(loggerName.lastIndexOf('.') + 1);
            String entry = "[" + LocalDateTime.now().format(TIME_FORMAT) + "] "
                    + event.getLevel() + " " + simpleName + " - " + event.getFormattedMessage();
            if (entries.size() == MAX_ENTRIES) {
                entries.removeFirst();
            }
            entries.addLast(entry);
        }
    }
}
