package dev.momentumdesk.reports;

import dev.momentumdesk.reports.TaxReport.Trade;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ReportsTest {
    static Trade trade(int no, String sym, String company, String side, long qty, String entry, String exit, String fees,
                       LocalDateTime open, LocalDateTime close) {
        BigDecimal q = BigDecimal.valueOf(qty), en = new BigDecimal(entry), ex = new BigDecimal(exit), fe = new BigDecimal(fees);
        BigDecimal cost = side.equals("LONG") ? q.multiply(en) : q.multiply(ex);
        BigDecimal proceeds = side.equals("LONG") ? q.multiply(ex) : q.multiply(en);
        return new Trade(no, sym, company, side, qty, open, close, en, ex, cost.setScale(2), proceeds.setScale(2),
                fe.setScale(2), proceeds.subtract(cost).subtract(fe).setScale(2), 0, "SHORT", null, null, "Manual");
    }

    static TaxReport sample(int n) {
        String[][] names = {{"ABCD", "Abcd Therapeutics Inc"}, {"XYZ", "Xyz Mining Corp"}, {"MULN", "Mullen Automotive Inc."},
                {"QQ", "Quantum Quarry Holdings, Ltd. Very Long Company Name Plc"}, {"BRK.B", "Berkshire Hathaway Inc"}};
        Random rnd = new Random(7);
        List<Trade> trades = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String[] c = names[i % names.length];
            double entry = 2 + rnd.nextInt(1800) / 100.0;
            double exit = entry * (0.9 + rnd.nextDouble() * 0.25);
            LocalDateTime open = LocalDateTime.of(2026, 1 + i * 11 / Math.max(1, n), 1 + i % 27, 9, 31 + i % 28);
            trades.add(trade(i + 1, c[0], c[1], i % 7 == 0 ? "SHORT" : "LONG", 100 + rnd.nextInt(20) * 100,
                    String.format(java.util.Locale.ROOT, "%.2f", entry), String.format(java.util.Locale.ROOT, "%.2f", exit),
                    i % 3 == 0 ? "1.25" : "0", open, open.plusMinutes(4 + i % 30)));
        }
        return new TaxReport(2026, "USD", "Europe/Berlin", "Jörg Müller", Instant.parse("2026-12-03T12:00:00Z"),
                TaxReportService.summarize(trades), TaxReportService.months(trades), TaxReportService.bySymbol(trades),
                trades, 2, null, false, 0);
    }

    @Test
    void paperTradesAreMarkedInTheSource() {
        Map<String, String> paper = Map.of("ALPACA#2", "Alpaca paper");
        assertEquals("ALPACA 2 (paper)", TaxReportService.sourceLabel("ALPACA#2", paper));
        assertEquals("ALPACA 5", TaxReportService.sourceLabel("ALPACA#5", paper));
        assertEquals("Manual", TaxReportService.sourceLabel(null, paper));
    }

    @Test
    void summaryCsvSaysWhetherPaperTradesAreIn() {
        TaxReport r = sample(3);
        TaxReport without = new TaxReport(r.year(), r.currency(), r.timezone(), r.owner(), r.generatedAt(), r.summary(),
                r.months(), r.symbols(), r.trades(), r.openTrades(), r.fxNote(), false, 4);
        assertTrue(new String(CsvExport.summary(without), StandardCharsets.UTF_8).contains("stats;paper_trades_not_included;4;"));
        TaxReport with = new TaxReport(r.year(), r.currency(), r.timezone(), r.owner(), r.generatedAt(), r.summary(),
                r.months(), r.symbols(), r.trades(), r.openTrades(), r.fxNote(), true, 4);
        assertTrue(new String(CsvExport.summary(with), StandardCharsets.UTF_8).contains("stats;paper_trades_included;4;"));
        assertTrue(TaxReportPdf.render(without).length > 0);
        assertTrue(TaxReportPdf.render(with).length > 0);
    }

    @Test
    void summaryAddsUp() {
        TaxReport r = sample(40);
        var s = r.summary();
        assertEquals(40, s.trades());
        assertEquals(0, s.net().compareTo(s.proceeds().subtract(s.cost()).subtract(s.fees())));
        assertEquals(0, s.net().compareTo(r.months().stream().map(TaxReport.Period::net).reduce(BigDecimal.ZERO, BigDecimal::add)));
        assertEquals(0, s.net().compareTo(r.symbols().stream().map(TaxReport.SymbolTotal::net).reduce(BigDecimal.ZERO, BigDecimal::add)));
        assertEquals(s.trades(), s.wins() + s.losses() + s.breakeven());
    }

    @Test
    void shortTradeProceedsComeFromOpeningSale() {
        Trade t = trade(1, "X", "", "SHORT", 100, "8", "7.5", "0", LocalDateTime.now(), LocalDateTime.now());
        assertEquals(new BigDecimal("800.00"), t.proceeds());
        assertEquals(new BigDecimal("50.00"), t.pnl());
    }

    @Test
    void csvIsPlainAndEscaped() {
        String csv = new String(CsvExport.trades(sample(3)), StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertEquals(4, lines.length);
        assertTrue(lines[0].startsWith("trade_no;symbol;company;side;quantity;open_date"));
        assertEquals("\"Quantum, \"\"Q\"\"\"", CsvExport.escape("Quantum, \"Q\""));
        assertEquals("\"Acme; Inc\"", CsvExport.escape("Acme; Inc"));
        assertEquals("'=HYPERLINK(1)", CsvExport.escape("=HYPERLINK(1)"));
        assertEquals("-12.5", CsvExport.escape("-12.5"));
        assertEquals("1500", CsvExport.num(new BigDecimal("1500.00")));
        String summary = new String(CsvExport.summary(sample(10)), StandardCharsets.UTF_8);
        assertTrue(summary.contains("\r\nmonth;2026-01;"));
        // USD file: decimal point
        assertTrue(lines[1].contains(";USD;"));
        assertTrue(lines[1].matches(".*;[0-9]+\\.[0-9]+;.*"));
    }

    @Test
    void euroCsvUsesDecimalComma() {
        assertEquals("-12,5", CsvExport.num(',', new BigDecimal("-12.50")));
        assertEquals("1500", CsvExport.num(',', new BigDecimal("1500.00")));
        assertEquals("-12,5", CsvExport.escape("-12,5"));   // a number, not a formula, and not quoted
        TaxReport usd = sample(3);
        TaxReport eur = new TaxReport(usd.year(), "EUR", usd.timezone(), usd.owner(), usd.generatedAt(), usd.summary(),
                usd.months(), usd.symbols(), usd.trades(), usd.openTrades(), usd.fxNote(), false, 0);
        String[] rows = new String(CsvExport.trades(eur), StandardCharsets.UTF_8).split("\r\n");
        assertTrue(rows[1].contains(";EUR;"));
        assertFalse(rows[1].matches(".*;-?[0-9]+\\.[0-9]+;.*"), rows[1]);
        assertTrue(rows[1].matches(".*;-?[0-9]+,[0-9]+;.*"), rows[1]);
    }

    @Test
    void parsesEcbCsv() {
        String csv = "KEY,FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE,OBS_STATUS\n"
                + "EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-01-02,1.0345,A\n"
                + "EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-01-05,1.0401,A\n";
        var m = EcbRates.parse(csv);
        assertEquals(new BigDecimal("1.0345"), m.floorEntry(LocalDate.of(2026, 1, 4)).getValue());
    }

    @Test
    void tidiesSecNames() {
        assertEquals("Acme Holdings Inc", CompanyNames.tidy("ACME HOLDINGS INC /DE/"));
        assertEquals("Davion Healthcare PLC", CompanyNames.tidy("DAVION HEALTHCARE PLC"));
        assertEquals("Apple Inc.", CompanyNames.tidy("Apple Inc."));
    }

    @Test
    void rendersPdf() throws Exception {
        for (int n : new int[]{0, 75}) {
            byte[] pdf = TaxReportPdf.render(sample(n));
            String head = new String(pdf, 0, 8, StandardCharsets.ISO_8859_1);
            assertTrue(head.startsWith("%PDF-1.4"));
            assertTrue(new String(pdf, StandardCharsets.ISO_8859_1).trim().endsWith("%%EOF"));
            String out = System.getProperty("pdf.out");
            if (out != null) Files.write(Path.of(out + "-" + n + ".pdf"), pdf);
        }
    }
}
