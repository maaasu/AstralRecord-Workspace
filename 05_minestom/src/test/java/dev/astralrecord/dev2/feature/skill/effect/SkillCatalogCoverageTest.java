package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import org.junit.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

public class SkillCatalogCoverageTest {
    @Test public void everyPublishedActiveSkillHasAnExecutor() throws Exception {
        var effects = new SkillEffects();
        var yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
        var active = new ArrayList<String>();
        var unsupported = new ArrayList<String>();
        try (var files = Files.list(Path.of("..", "40_filebase", "30.features.skill"))) {
            for (var file : files.filter(path -> path.getFileName().toString().matches("v1\\..+\\.yml")).sorted().toList()) {
                var definition = (Map<?, ?>) yaml.load(Files.readString(file));
                if (definition.get("passive") instanceof Map<?, ?>) continue;
                var id = (String) definition.get("implementationId");
                active.add(id);
                if (!effects.supports(id)) unsupported.add(id);
            }
        }
        assertEquals(96, active.size());
        assertTrue("実行処理のないアクティブスキル " + unsupported, unsupported.isEmpty());
    }
}
