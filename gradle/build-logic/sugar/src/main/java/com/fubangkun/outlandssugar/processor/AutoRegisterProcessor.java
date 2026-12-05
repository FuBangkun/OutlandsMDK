package com.fubangkun.outlandssugar.processor;

import com.fubangkun.outlandssugar.registry.AutoRegister;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedOptions;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generates Forge registry event subscribers for {@link AutoRegister} fields.
 *
 * <p>Only the common class registers entries. The model bindings live in a second class annotated
 * with {@code Side.CLIENT}, because {@code ModelLoader} and {@code ModelRegistryEvent} are client
 * classes and loading them on a dedicated server would fail with {@code NoClassDefFoundError}.
 */
@SupportedAnnotationTypes({
        "com.fubangkun.outlandssugar.registry.AutoRegister",
        "com.fubangkun.outlandssugar.registry.AutoRegister.Skip"
})
@SupportedOptions({
        AutoRegisterProcessor.MOD_ID,
        AutoRegisterProcessor.REGISTER_PACKAGE,
        AutoRegisterProcessor.RESOURCES_DIR
})
public final class AutoRegisterProcessor extends AbstractProcessor {
    static final String MOD_ID = "outlands.modId";
    static final String REGISTER_PACKAGE = "outlands.registerPackage";
    static final String RESOURCES_DIR = "outlands.resourcesDir";

    private static final String REGISTRY_ENTRY = "net.minecraftforge.registries.IForgeRegistryEntry";
    private static final String BLOCK = "net.minecraft.block.Block";
    private static final String ITEM = "net.minecraft.item.Item";
    private static final Pattern UPPER_BOUNDARY = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])");

    private record EntrySpec(
            VariableElement element,
            String reference,
            String registryName,
            String registryType,
            boolean block,
            boolean item,
            boolean itemBlock,
            boolean model) {
    }

    private final List<EntrySpec> entries = new ArrayList<>();
    private boolean generated;

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        Messager messager = processingEnv.getMessager();
        Elements elements = processingEnv.getElementUtils();
        Types types = processingEnv.getTypeUtils();

        for (Element element : roundEnv.getElementsAnnotatedWith(AutoRegister.class)) {
            if (element.getKind() == ElementKind.FIELD) {
                AutoRegister annotation = element.getAnnotation(AutoRegister.class);
                collectField((VariableElement) element, annotation, messager, elements, types);
            } else if (element.getKind() == ElementKind.CLASS) {
                AutoRegister defaults = element.getAnnotation(AutoRegister.class);
                for (Element enclosed : element.getEnclosedElements()) {
                    if (enclosed.getKind() != ElementKind.FIELD
                            || enclosed.getAnnotation(AutoRegister.Skip.class) != null) {
                        continue;
                    }
                    AutoRegister own = enclosed.getAnnotation(AutoRegister.class);
                    collectField((VariableElement) enclosed, own != null ? own : defaults,
                            messager, elements, types);
                }
            } else {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "@AutoRegister can only be applied to a field or a class.", element);
            }
        }

        if (!roundEnv.processingOver() && !generated && !entries.isEmpty()) {
            generated = true;
            try {
                generate(messager);
            } catch (IOException exception) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "Failed to generate registry classes: " + exception.getMessage());
            }
        }
        return true;
    }

    private void collectField(
            VariableElement field,
            AutoRegister annotation,
            Messager messager,
            Elements elements,
            Types types) {
        Set<Modifier> modifiers = field.getModifiers();
        if (!modifiers.contains(Modifier.PUBLIC)
                || !modifiers.contains(Modifier.STATIC)
                || !modifiers.contains(Modifier.FINAL)) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                    "@AutoRegister fields must be public static final.", field);
            return;
        }
        TypeMirror fieldType = field.asType();
        if (fieldType.getKind() != TypeKind.DECLARED) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                    "@AutoRegister fields must have a class type.", field);
            return;
        }
        TypeElement registryEntry = elements.getTypeElement(REGISTRY_ENTRY);
        if (registryEntry == null
                || !types.isSubtype(types.erasure(fieldType), types.erasure(registryEntry.asType()))) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                    "@AutoRegister field is not an IForgeRegistryEntry: " + fieldType, field);
            return;
        }
        String registryType = registryType(fieldType, types, elements);
        if (registryType == null) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                    "Could not determine the registry type of " + fieldType
                            + "; the field must extend IForgeRegistryEntry.Impl<T>.", field);
            return;
        }

        String name = annotation.value().isBlank() ? snakeCase(field.getSimpleName().toString())
                : annotation.value().trim();
        if (!name.matches("[a-z0-9_.-]+")) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                    "Invalid registry name '" + name + "'; use lowercase letters, digits, '_', '.' or '-'.", field);
            return;
        }
        boolean block = isSubtype(fieldType, BLOCK, types, elements);
        boolean item = isSubtype(fieldType, ITEM, types, elements);
        boolean itemBlock = block && annotation.itemBlock();
        boolean model = (item || itemBlock) && annotation.model();

        TypeElement owner = enclosingType(field);
        String reference = owner.getQualifiedName() + "." + field.getSimpleName();
        entries.add(new EntrySpec(field, reference, name, registryType, block, item, itemBlock, model));
    }

    private static TypeElement enclosingType(Element element) {
        Element current = element.getEnclosingElement();
        while (current != null && current.getKind() != ElementKind.CLASS) {
            current = current.getEnclosingElement();
        }
        return (TypeElement) current;
    }

    private static boolean isSubtype(
            TypeMirror type, String qualifiedName, Types types, Elements elements) {
        TypeElement target = elements.getTypeElement(qualifiedName);
        return target != null && types.isSubtype(types.erasure(type), types.erasure(target.asType()));
    }

    /**
     * Finds the {@code T} of {@code IForgeRegistryEntry.Impl<T>} by walking the type hierarchy.
     */
    private static String registryType(TypeMirror fieldType, Types types, Elements elements) {
        Deque<TypeMirror> queue = new ArrayDeque<>();
        queue.add(fieldType);
        Set<String> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            TypeMirror current = queue.poll();
            if (current.getKind() != TypeKind.DECLARED) {
                continue;
            }
            DeclaredType declared = (DeclaredType) current;
            Element element = declared.asElement();
            if (!(element instanceof TypeElement typeElement)) {
                continue;
            }
            String qualified = typeElement.getQualifiedName().toString();
            if (!visited.add(qualified)) {
                continue;
            }
            if (REGISTRY_ENTRY.equals(qualified)) {
                List<? extends TypeMirror> arguments = declared.getTypeArguments();
                if (!arguments.isEmpty() && arguments.getFirst() instanceof DeclaredType argument) {
                    Element argumentElement = argument.asElement();
                    if (argumentElement instanceof TypeElement argumentType) {
                        return argumentType.getQualifiedName().toString();
                    }
                }
            }
            queue.addAll(types.directSupertypes(declared));
        }
        return null;
    }

    private static String snakeCase(String name) {
        Matcher matcher = UPPER_BOUNDARY.matcher(name);
        String separated = matcher.replaceAll("_");
        return separated.replaceAll("[_\\s-]+", "_").toLowerCase(Locale.ROOT);
    }

    private void generate(Messager messager) throws IOException {
        Map<String, String> options = processingEnv.getOptions();
        String modId = options.getOrDefault(MOD_ID, "").trim();
        if (modId.isEmpty()) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                    "Set -Aoutlands.modId=<mod_id> to use @AutoRegister.");
            return;
        }
        String registerPackage = options.getOrDefault(REGISTER_PACKAGE, "").trim();
        if (registerPackage.isEmpty()) {
            String first = entries.getFirst().reference();
            registerPackage = first.substring(0, first.lastIndexOf('.') + 1).replaceFirst("\\.$", "") + ".registry";
        }
        if (!SourceVersion.isName(registerPackage)) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                    "Invalid -Aoutlands.registerPackage: " + registerPackage);
            return;
        }

        Map<String, List<EntrySpec>> groups = new LinkedHashMap<>();
        for (EntrySpec entry : entries) {
            groups.computeIfAbsent(entry.registryType(), ignored -> new ArrayList<>()).add(entry);
        }
        List<String> common = commonClass(modId, registerPackage, groups);
        write(registerPackage + ".AutoRegistries", common, entries.stream().map(EntrySpec::element).toArray(Element[]::new));

        List<EntrySpec> models = entries.stream().filter(EntrySpec::model).toList();
        if (!models.isEmpty()) {
            String resources = options.getOrDefault(RESOURCES_DIR, "").trim();
            for (EntrySpec entry : models) {
                if (!resources.isEmpty()) {
                    Path model = Path.of(resources, "assets", modId, "models", "item",
                            entry.registryName() + ".json");
                    if (!Files.isRegularFile(model)) {
                        messager.printMessage(Diagnostic.Kind.WARNING,
                                "Missing item model " + model + " for @" + AutoRegister.class.getSimpleName()
                                        + " field '" + entry.reference() + "'.", entry.element());
                    }
                }
            }
            List<String> client = clientClass(modId, registerPackage, models);
            write(registerPackage + ".AutoClientRegistries", client,
                    models.stream().map(EntrySpec::element).toArray(Element[]::new));
        }
    }

    private static List<String> commonClass(
            String modId, String registerPackage, Map<String, List<EntrySpec>> groups) {
        List<String> lines = new ArrayList<>();
        lines.add("// Generated by AutoRegisterProcessor. Do not edit.");
        lines.add("package " + registerPackage + ";");
        lines.add("");
        lines.add("@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid = " + quote(modId) + ")");
        lines.add("public final class AutoRegistries {");
        lines.add("    private AutoRegistries() {");
        lines.add("    }");

        // An ItemBlock is an Item, so it must be registered during the item event. If a project
        // declares blocks but no items, the item event still has to be emitted for their forms.
        List<EntrySpec> itemBlocks = new ArrayList<>();
        for (List<EntrySpec> group : groups.values()) {
            for (EntrySpec entry : group) {
                if (entry.itemBlock()) {
                    itemBlocks.add(entry);
                }
            }
        }
        if (!itemBlocks.isEmpty()) {
            groups.computeIfAbsent(ITEM, ignored -> new ArrayList<>());
        }

        List<String> usedMethods = new ArrayList<>();
        int itemBlockIndex = 0;
        for (Map.Entry<String, List<EntrySpec>> group : groups.entrySet()) {
            String registryType = group.getKey();
            String simpleName = registryType.substring(registryType.lastIndexOf('.') + 1);
            String method = "register" + pluralize(simpleName);
            int suffix = 2;
            while (usedMethods.contains(method)) {
                method = "register" + pluralize(simpleName) + suffix++;
            }
            usedMethods.add(method);

            lines.add("");
            lines.add("    @net.minecraftforge.fml.common.eventhandler.SubscribeEvent");
            lines.add("    public static void " + method
                    + "(net.minecraftforge.event.RegistryEvent.Register<" + registryType + "> event) {");
            for (EntrySpec entry : group.getValue()) {
                lines.add("        if (" + entry.reference() + ".getRegistryName() == null) {");
                lines.add("            " + entry.reference()
                        + ".setRegistryName(new net.minecraft.util.ResourceLocation("
                        + quote(modId) + ", " + quote(entry.registryName()) + "));");
                if (entry.block() || entry.item()) {
                    lines.add("            " + entry.reference()
                            + ".setTranslationKey(" + quote(modId + "." + entry.registryName()) + ");");
                }
                lines.add("        }");
                lines.add("        event.getRegistry().register(" + entry.reference() + ");");
            }
            if (ITEM.equals(registryType)) {
                for (EntrySpec entry : itemBlocks) {
                    String variable = "itemBlock" + itemBlockIndex++;
                    lines.add("        net.minecraft.item.ItemBlock " + variable
                            + " = new net.minecraft.item.ItemBlock(" + entry.reference() + ");");
                    lines.add("        " + variable + ".setRegistryName(" + entry.reference()
                            + ".getRegistryName());");
                    lines.add("        " + variable + ".setTranslationKey("
                            + quote(modId + "." + entry.registryName()) + ");");
                    lines.add("        event.getRegistry().register(" + variable + ");");
                }
            }
            lines.add("    }");
        }
        lines.add("}");
        return lines;
    }

    private static List<String> clientClass(String modId, String registerPackage, List<EntrySpec> models) {
        List<String> lines = new ArrayList<>();
        lines.add("// Generated by AutoRegisterProcessor. Do not edit.");
        lines.add("package " + registerPackage + ";");
        lines.add("");
        lines.add("@net.minecraftforge.fml.common.Mod.EventBusSubscriber(");
        lines.add("        value = net.minecraftforge.fml.relauncher.Side.CLIENT, modid = " + quote(modId) + ")");
        lines.add("public final class AutoClientRegistries {");
        lines.add("    private AutoClientRegistries() {");
        lines.add("    }");
        lines.add("");
        lines.add("    @net.minecraftforge.fml.common.eventhandler.SubscribeEvent");
        lines.add("    public static void registerModels(net.minecraftforge.client.event.ModelRegistryEvent event) {");
        int index = 0;
        for (EntrySpec entry : models) {
            String variable = "modelItem" + index++;
            if (entry.block()) {
                lines.add("        net.minecraft.item.Item " + variable
                        + " = net.minecraft.item.Item.getItemFromBlock(" + entry.reference() + ");");
                lines.add("        if (" + variable + " != null) {");
                lines.add("            bindModel(" + variable + ");");
                lines.add("        }");
            } else {
                lines.add("        bindModel(" + entry.reference() + ");");
            }
        }
        lines.add("    }");
        lines.add("");
        lines.add("    private static void bindModel(net.minecraft.item.Item item) {");
        lines.add("        net.minecraftforge.client.model.ModelLoader.setCustomModelResourceLocation(item, 0,");
        lines.add("                new net.minecraft.client.renderer.block.model.ModelResourceLocation(");
        lines.add("                        item.getRegistryName(), \"inventory\"));");
        lines.add("    }");
        lines.add("}");
        return lines;
    }

    private static String pluralize(String simpleName) {
        return simpleName.endsWith("s") ? simpleName + "es" : simpleName + "s";
    }

    private static String quote(String value) {
        StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '\\' -> result.append("\\\\");
                case '"' -> result.append("\\\"");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                default -> result.append(character);
            }
        }
        return result.append('"').toString();
    }

    private void write(String qualifiedName, List<String> lines, Element[] originating) throws IOException {
        Filer filer = processingEnv.getFiler();
        JavaFileObject file = filer.createSourceFile(qualifiedName, originating);
        try (Writer writer = file.openWriter()) {
            for (String line : lines) {
                writer.write(line);
                writer.write('\n');
            }
        }
    }
}
