package io.github.fubangkun.outlandsgradle.internal;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Applies access transformer files to the SRG game jar. The files are written with MCP member
 * names, which are mapped to SRG here; the same mapping is what {@link RemapJarTask} applies to the
 * files a reobfuscated jar declares.
 */
@org.gradle.work.DisableCachingByDefault(
        because = "Network and jar preparation tasks are not cacheable")
public abstract class AccessTransformerTask extends DefaultTask {
    /** The SRG name of a member; a member that is not a game member keeps its name. */
    private static String toSrg(
            MappingSet mappings, String className, String member, String descriptor) {
        if (descriptor != null && descriptor.startsWith("(")) {
            return mappings.mapMethodToSrg(className, member, descriptor);
        }
        String field = mappings.mapFieldToSrg(className, member, descriptor);
        if (!field.equals(member)) {
            return field;
        }
        return descriptor == null ? mappings.mapMethodToSrg(className, member, null) : field;
    }

    private static Rule parseRule(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 2 || parts[0].isBlank()) {
            return null;
        }
        Rule rule = new Rule();
        String modifier = parts[0].toLowerCase(Locale.ROOT);
        if (modifier.contains("-")) {
            String[] split = modifier.split("-", 2);
            modifier = split[0];
            rule.removeFinal = true;
        }
        rule.modifier = modifier;
        rule.className = parts[1].replace('.', '/');
        rule.member = parts.length > 2 ? parts[2] : null;
        rule.descriptor = parts.length > 3 ? parts[3].replace('.', '/') : null;
        // A method may carry its descriptor in the same token, as in `func_110569_e()V`.
        if (rule.member != null) {
            int parenthesis = rule.member.indexOf('(');
            if (parenthesis > 0) {
                rule.descriptor = rule.member.substring(parenthesis);
                rule.member = rule.member.substring(0, parenthesis);
            }
        }
        return rule;
    }

    /**
     * Rewrites the member names of an access transformer from MCP to SRG. Everything else on a
     * line, comments included, is kept as it is.
     */
    static String remapToSrg(InputStream input, MappingSet mappings) throws IOException {
        StringBuilder result = new StringBuilder();
        BufferedReader reader =
                new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            result.append(remapLine(line, mappings)).append('\n');
        }
        return result.toString();
    }

    private static String remapLine(String line, MappingSet mappings) {
        int comment = line.indexOf('#');
        String entry = comment < 0 ? line : line.substring(0, comment);
        Rule rule = parseRule(entry);
        if (rule == null || rule.member == null) {
            return line;
        }
        String member = toSrg(mappings, rule.className, rule.member, rule.descriptor);
        String[] parts = entry.trim().split("\\s+");
        boolean attachedDescriptor = parts.length > 2 && parts[2].indexOf('(') > 0;
        String rewritten =
                parts[0]
                        + " "
                        + parts[1]
                        + " "
                        + member
                        + (rule.descriptor == null
                                ? ""
                                : (attachedDescriptor ? rule.descriptor : " " + rule.descriptor));
        return comment < 0 ? rewritten : rewritten + " " + line.substring(comment);
    }

    private static boolean descriptorMatches(String actual, String expected) {
        if (expected == null) {
            return true;
        }
        return actual.equals(expected) || actual.equals(expected.replace('.', '/'));
    }

    private static int classAccess(int access, Rule rule) {
        int result = access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE);
        switch (rule.modifier) {
            case "public" -> result |= Opcodes.ACC_PUBLIC;
            case "protected" -> result |= Opcodes.ACC_PROTECTED;
            case "private" -> result |= Opcodes.ACC_PRIVATE;
            default -> {
                // "default" leaves package-private access.
            }
        }
        if (rule.removeFinal) {
            result &= ~Opcodes.ACC_FINAL;
        }
        return result;
    }

    private static int memberAccess(int access, Rule rule) {
        int result = classAccess(access, rule);
        if (rule.removeFinal) {
            result &= ~Opcodes.ACC_FINAL;
        }
        return result;
    }

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getSrgJar();

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getMcpMappings();

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFiles
    public abstract ConfigurableFileCollection getAccessTransformers();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @TaskAction
    public void apply() throws Exception {
        Map<String, List<Rule>> rules = readRules();
        Path input = getSrgJar().get().getAsFile().toPath();
        Path output = getOutputJar().get().getAsFile().toPath();
        Files.createDirectories(output.getParent());

        try (ZipFile zip = new ZipFile(input.toFile());
                ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(output))) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            byte[] buffer = new byte[8192];
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(0L);
                out.putNextEntry(copy);
                if (entry.isDirectory()) {
                    out.closeEntry();
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    String className =
                            entry.getName().endsWith(".class")
                                    ? entry.getName()
                                            .substring(
                                                    0, entry.getName().length() - ".class".length())
                                    : null;
                    List<Rule> classRules = className == null ? null : rules.get(className);
                    if (classRules == null) {
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                        }
                    } else {
                        ClassNode node = new ClassNode();
                        new ClassReader(in).accept(node, 0);
                        for (Rule rule : classRules) {
                            applyRule(node, rule);
                        }
                        ClassWriter writer = new ClassWriter(0);
                        node.accept(writer);
                        out.write(writer.toByteArray());
                    }
                }
                out.closeEntry();
            }
        }
    }

    private Map<String, List<Rule>> readRules() throws IOException {
        MappingSet mappings =
                MappingSet.load(
                        getSrgJar().get().getAsFile().toPath(),
                        getMcpMappings().get().getAsFile().toPath());
        Map<String, List<Rule>> result = new HashMap<>();
        for (var file : getAccessTransformers().getFiles()) {
            try (BufferedReader reader =
                    Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int comment = line.indexOf('#');
                    if (comment >= 0) {
                        line = line.substring(0, comment);
                    }
                    line = line.trim();
                    Rule rule = parseRule(line);
                    if (rule == null) {
                        continue;
                    }
                    if (rule.member != null) {
                        rule.member = toSrg(mappings, rule.className, rule.member, rule.descriptor);
                    }
                    result.computeIfAbsent(rule.className, ignored -> new ArrayList<>()).add(rule);
                }
            }
        }
        return result;
    }

    private void applyRule(ClassNode node, Rule rule) {
        if (rule.member == null) {
            node.access = classAccess(node.access, rule);
            return;
        }
        for (FieldNode field : node.fields) {
            if (field.name.equals(rule.member) && descriptorMatches(field.desc, rule.descriptor)) {
                field.access = memberAccess(field.access, rule);
            }
        }
        for (MethodNode method : node.methods) {
            if (method.name.equals(rule.member)
                    && descriptorMatches(method.desc, rule.descriptor)) {
                method.access = memberAccess(method.access, rule);
            }
        }
    }

    private static final class Rule {
        String modifier;
        String className;
        String member;
        String descriptor;
        boolean removeFinal;
    }
}
