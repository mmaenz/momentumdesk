package dev.momentumdesk.market;

import java.time.*;

/** US equity session phases in New York time. Exchange holidays are not modelled. */
public final class MarketClock {
    public static final ZoneId NY = ZoneId.of("America/New_York");

    public enum Session { PRE_MARKET, REGULAR, AFTER_HOURS, CLOSED }

    private MarketClock() {}

    public static Session session(Instant now) {
        ZonedDateTime t = now.atZone(NY);
        DayOfWeek d = t.getDayOfWeek();
        if (d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY) return Session.CLOSED;
        LocalTime lt = t.toLocalTime();
        if (lt.isBefore(LocalTime.of(4, 0))) return Session.CLOSED;
        if (lt.isBefore(LocalTime.of(9, 30))) return Session.PRE_MARKET;
        if (lt.isBefore(LocalTime.of(16, 0))) return Session.REGULAR;
        if (lt.isBefore(LocalTime.of(20, 0))) return Session.AFTER_HOURS;
        return Session.CLOSED;
    }

    public static LocalDate today() {
        return LocalDate.now(NY);
    }

    public static LocalDate dateOf(Instant t) {
        return t.atZone(NY).toLocalDate();
    }

    public static Instant startOfDay(LocalDate d) {
        return d.atStartOfDay(NY).toInstant();
    }
}
