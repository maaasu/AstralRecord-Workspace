package dev.astralrecord.dev2.feature.scripting;

import java.io.IOException;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertThrows;

public class SpectralAttunementProgramTest {
    @Test public void rejectsChangingTheEventOrMarkSemantics() {
        String approved = """
                {"version":1,"operation":"addSharedSpectralMark","phase":"effectiveNormalBowHit","presentation":"spectralResonance"}
                """;
        for (String invalid : List.of(approved.replace("effectiveNormalBowHit", "allHits"),
                approved.replace("addSharedSpectralMark", "addUnboundedMark"), approved.replace("1", "1.5"),
                approved.replace("\"version\":1", "\"version\":1,\"version\":1"),
                approved.replace(",\"presentation\":\"spectralResonance\"", ""), approved + "{}")) {
            assertThrows(IOException.class, () -> SpectralAttunementProgram.parse(invalid));
        }
    }
}
