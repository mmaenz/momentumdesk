package dev.momentumdesk.system;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SetupCommandTest {
    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> valid() {
        Map<String, String> m = new HashMap<>();
        m.put("displayName", "Jane Trader");
        m.put("username", "jane.t");
        m.put("email", "jane@example.com");
        m.put("password", "correct horse");
        return m;
    }

    @Test
    void readsBase64LinesIncludingSpecialCharacters() throws Exception {
        String input = "displayName=" + b64("Jörg Müller") + "\npassword=" + b64("p=ss:wörd \"x\"") + "\nfmpKey=\n\ngarbage\n";
        Map<String, String> v = SetupCommand.read(new BufferedReader(new StringReader(input)));
        assertEquals("Jörg Müller", v.get("displayName"));
        assertEquals("p=ss:wörd \"x\"", v.get("password"));
        assertEquals("", v.get("fmpKey"));
        assertEquals(3, v.size());
    }

    @Test
    void validatesAccountFields() {
        assertTrue(SetupCommand.validate(valid()).isEmpty());

        var m = valid();
        m.put("username", "x");
        m.put("email", "nope");
        m.put("password", "short");
        m.put("displayName", " ");
        assertEquals(4, SetupCommand.validate(m).size());

        m = valid();
        m.put("alpacaKey", "PK123");
        assertEquals(1, SetupCommand.validate(m).size(), "Alpaca key without secret");
        m.put("alpacaSecret", "s");
        assertTrue(SetupCommand.validate(m).isEmpty());
    }
}
