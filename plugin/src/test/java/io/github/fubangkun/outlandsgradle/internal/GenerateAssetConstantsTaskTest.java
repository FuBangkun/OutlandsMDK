package io.github.fubangkun.outlandsgradle.internal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;

class GenerateAssetConstantsTaskTest {
    @Test
    void textureConstantsUseRuntimeTextureResourceLocations() throws Exception {
        Path projectDir = Files.createTempDirectory("outlands-asset-constants-test");
        Path assets = projectDir.resolve("assets/testmod");
        Files.createDirectories(assets.resolve("textures/blocks"));
        Files.write(assets.resolve("textures/blocks/foo_bar.png"), new byte[] {1});

        Project project = ProjectBuilder.builder().withProjectDir(projectDir.toFile()).build();
        GenerateAssetConstantsTask task =
                project.getTasks()
                        .create("generateAssetConstants", GenerateAssetConstantsTask.class);
        task.getModId().set("testmod");
        task.getPackageName().set("com.example.testmod.assets");
        task.getI18nMissingMode().set("off");
        task.getKinds().set(List.of("textures"));
        task.getAssetsDirectory()
                .set(project.getLayout().getProjectDirectory().dir("assets/testmod"));
        task.getOutputDirectory().set(project.getLayout().getProjectDirectory().dir("generated"));

        task.generate();

        String code = Files.readString(projectDir.resolve("generated/ModTextures.java"));
        assertTrue(
                code.contains(
                        "new net.minecraft.util.ResourceLocation(\"testmod:textures/blocks/foo_bar.png\")"));
        assertFalse(
                code.contains(
                        "new net.minecraft.util.ResourceLocation(\"testmod:blocks/foo_bar.png\")"));
    }
}
