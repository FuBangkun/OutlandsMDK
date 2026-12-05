package com.fubangkun.outlandssugar.processor;

import com.fubangkun.outlandssugar.nbt.NbtField;
import com.fubangkun.outlandssugar.nbt.NbtIgnore;
import com.fubangkun.outlandssugar.nbt.NbtSerializable;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Generates NBT helpers for {@link NbtSerializable} classes and records in the same package.
 *
 * <p>The helper lives beside the annotated type so package-private and protected fields can be
 * accessed without widening them. Private fields require matching accessors. Final fields are only
 * accepted when they implement {@code INBTSerializable}, which is populated in place.
 */
@SupportedAnnotationTypes({
        "com.fubangkun.outlandssugar.nbt.NbtSerializable",
        "com.fubangkun.outlandssugar.nbt.NbtField",
        "com.fubangkun.outlandssugar.nbt.NbtIgnore"
})
public final class NbtSerializableProcessor extends AbstractProcessor {
    private static final String COMPOUND = "net.minecraft.nbt.NBTTagCompound";
    private static final String LIST_TAG = "net.minecraft.nbt.NBTTagList";
    private static final String NBT_UTIL = "net.minecraft.nbt.NBTUtil";
    private static final String INBT = "net.minecraftforge.common.util.INBTSerializable";
    private static final String UUID = "java.util.UUID";
    private static final String BLOCK_POS = "net.minecraft.util.math.BlockPos";
    private static final String ITEM_STACK = "net.minecraft.item.ItemStack";
    private static final String RESOURCE_LOCATION = "net.minecraft.util.ResourceLocation";
    private static final String LIST = "java.util.List";

    private enum Kind {
        BOOLEAN, BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, BYTE_ARRAY, INT_ARRAY, STRING, UUID,
        BLOCK_POS, ITEM_STACK, RESOURCE_LOCATION, NBT_COMPOUND, ENUM, INBT, NESTED_RECORD,
        NESTED_CLASS, LIST, UNSUPPORTED
    }

    /** A field plus the expressions the generated helper uses to access it. */
    private record Field(
            String name,
            String key,
            boolean optional,
            TypeMirror type,
            Kind kind,
            String get,
            String setPrefix,
            String setSuffix,
            boolean inPlace) {
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        Messager messager = processingEnv.getMessager();
        for (Element element : roundEnv.getElementsAnnotatedWith(NbtSerializable.class)) {
            if (!(element instanceof TypeElement type)) {
                continue;
            }
            List<Field> fields = collect(type, messager);
            if (fields == null) {
                continue;
            }
            boolean record = type.getKind() == ElementKind.RECORD;
            List<String> source = record ? recordHelper(type, fields) : classHelper(type, fields);
            Elements elements = processingEnv.getElementUtils();
            String packageName = elements.getPackageOf(type).getQualifiedName().toString();
            String simple = type.getSimpleName() + "Nbt";
            String qualified = packageName.isEmpty() ? simple : packageName + "." + simple;
            try {
                write(qualified, source, type);
            } catch (IOException exception) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "Failed to generate NBT helper: " + exception.getMessage(), type);
            }
        }
        return true;
    }

    private List<Field> collect(TypeElement type, Messager messager) {
        boolean optIn = type.getAnnotation(NbtSerializable.class).optIn();
        boolean record = type.getKind() == ElementKind.RECORD;
        List<Field> fields = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        List<? extends Element> candidates = record ? type.getRecordComponents() : type.getEnclosedElements();

        for (Element candidate : candidates) {
            boolean component = candidate.getKind() == ElementKind.RECORD_COMPONENT;
            if (!component && candidate.getKind() != ElementKind.FIELD) {
                continue;
            }
            NbtField annotation = candidate.getAnnotation(NbtField.class);
            if (!component) {
                Set<Modifier> modifiers = candidate.getModifiers();
                if (modifiers.contains(Modifier.STATIC) || modifiers.contains(Modifier.TRANSIENT)
                        || candidate.getAnnotation(NbtIgnore.class) != null) {
                    continue;
                }
                if (optIn && annotation == null) {
                    continue;
                }
            }
            String name = candidate.getSimpleName().toString();
            String key = annotation != null && !annotation.value().isBlank() ? annotation.value() : name;
            if (!keys.add(key)) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "Duplicate NBT key '" + key + "' in " + type.getQualifiedName(), candidate);
                return null;
            }
            boolean optional = annotation == null || annotation.optional();
            TypeMirror fieldType = candidate.asType();
            Kind kind = kind(fieldType);
            if (kind == Kind.UNSUPPORTED) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                        "Unsupported NBT field type: " + fieldType, candidate);
                return null;
            }

            String get = name;
            String setPrefix = name + " = ";
            String setSuffix = "";
            boolean inPlace = false;
            if (component) {
                get = name + "()";
                setPrefix = "";
                setSuffix = "";
                if (kind == Kind.INBT) {
                    messager.printMessage(Diagnostic.Kind.ERROR,
                            "INBTSerializable record components cannot be deserialized in place. "
                                    + "Use a class with a final field instead.", candidate);
                    return null;
                }
            } else {
                VariableElement field = (VariableElement) candidate;
                if (field.getModifiers().contains(Modifier.PRIVATE)) {
                    String getter = getterName(type, name, fieldType);
                    String setter = setterName(type, name);
                    if (getter == null || setter == null) {
                        messager.printMessage(Diagnostic.Kind.ERROR,
                                "Private field '" + name + "' needs " + getterHint(name, fieldType)
                                        + "() and set" + capitalize(name) + "(...) in "
                                        + type.getQualifiedName() + ", or must be package-private.", candidate);
                        return null;
                    }
                    get = getter + "()";
                    setPrefix = setter + "(";
                    setSuffix = ")";
                } else if (field.getModifiers().contains(Modifier.FINAL)) {
                    if (kind != Kind.INBT) {
                        messager.printMessage(Diagnostic.Kind.ERROR,
                                "Final field '" + name + "' cannot be deserialized. Remove final, add "
                                        + "@NbtIgnore, or implement INBTSerializable<NBTTagCompound> "
                                        + "for in-place loading.", candidate);
                        return null;
                    }
                    inPlace = true;
                    setPrefix = "";
                    setSuffix = "";
                }
            }
            fields.add(new Field(name, key, optional, fieldType, kind, get, setPrefix, setSuffix, inPlace));
        }
        return fields;
    }

    private static String capitalize(String name) {
        return name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static String getterHint(String name, TypeMirror type) {
        return type.getKind() == TypeKind.BOOLEAN ? "is" + capitalize(name) : "get" + capitalize(name);
    }

    private String getterName(TypeElement type, String name, TypeMirror fieldType) {
        for (String candidate : new String[]{"get" + capitalize(name), "is" + capitalize(name)}) {
            for (ExecutableElement method : ElementFilter.methodsIn(
                    processingEnv.getElementUtils().getAllMembers(type))) {
                if (method.getSimpleName().contentEquals(candidate)
                        && method.getParameters().isEmpty()
                        && !method.getModifiers().contains(Modifier.PRIVATE)
                        && processingEnv.getTypeUtils().isSameType(
                        processingEnv.getTypeUtils().erasure(method.getReturnType()),
                        processingEnv.getTypeUtils().erasure(fieldType))) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private String setterName(TypeElement type, String name) {
        String candidate = "set" + capitalize(name);
        for (ExecutableElement method : ElementFilter.methodsIn(
                processingEnv.getElementUtils().getAllMembers(type))) {
            if (method.getSimpleName().contentEquals(candidate)
                    && method.getParameters().size() == 1
                    && !method.getModifiers().contains(Modifier.PRIVATE)) {
                return candidate;
            }
        }
        return null;
    }

    private Kind kind(TypeMirror type) {
        Types types = processingEnv.getTypeUtils();
        Elements elements = processingEnv.getElementUtils();
        return switch (type.getKind()) {
            case BOOLEAN -> Kind.BOOLEAN;
            case BYTE -> Kind.BYTE;
            case SHORT -> Kind.SHORT;
            case INT -> Kind.INT;
            case LONG -> Kind.LONG;
            case FLOAT -> Kind.FLOAT;
            case DOUBLE -> Kind.DOUBLE;
            case ARRAY -> {
                TypeMirror component = ((ArrayType) type).getComponentType();
                yield component.getKind() == TypeKind.BYTE ? Kind.BYTE_ARRAY
                        : component.getKind() == TypeKind.INT ? Kind.INT_ARRAY : Kind.UNSUPPORTED;
            }
            case DECLARED -> {
                TypeElement element = (TypeElement) ((DeclaredType) type).asElement();
                String qualified = element.getQualifiedName().toString();
                if ("java.lang.String".equals(qualified)) {
                    yield Kind.STRING;
                }
                if (qualified.equals(UUID)) {
                    yield Kind.UUID;
                }
                if (qualified.equals(BLOCK_POS)) {
                    yield Kind.BLOCK_POS;
                }
                if (qualified.equals(ITEM_STACK)) {
                    yield Kind.ITEM_STACK;
                }
                if (qualified.equals(RESOURCE_LOCATION)) {
                    yield Kind.RESOURCE_LOCATION;
                }
                if (qualified.equals(COMPOUND)) {
                    yield Kind.NBT_COMPOUND;
                }
                if (element.getKind() == ElementKind.ENUM) {
                    yield Kind.ENUM;
                }
                if (isInbt(type)) {
                    yield Kind.INBT;
                }
                if (element.getAnnotation(NbtSerializable.class) != null) {
                    yield element.getKind() == ElementKind.RECORD
                            ? Kind.NESTED_RECORD : Kind.NESTED_CLASS;
                }
                TypeElement list = elements.getTypeElement(LIST);
                if (list != null && types.isSubtype(types.erasure(type), types.erasure(list.asType()))) {
                    yield Kind.LIST;
                }
                yield Kind.UNSUPPORTED;
            }
            default -> Kind.UNSUPPORTED;
        };
    }

    private boolean isInbt(TypeMirror type) {
        Types types = processingEnv.getTypeUtils();
        TypeElement target = processingEnv.getElementUtils().getTypeElement(INBT);
        return target != null && types.isSubtype(types.erasure(type), types.erasure(target.asType()));
    }

    private static List<String> classHelper(TypeElement type, List<Field> fields) {
        String qualified = type.getQualifiedName().toString();
        List<String> lines = header(type);
        lines.add("");
        lines.add("    public static " + COMPOUND + " write(" + qualified + " target, " + COMPOUND + " nbt) {");
        for (Field field : fields) {
            writeField(lines, field, "target." + field.get());
        }
        lines.add("        return nbt;");
        lines.add("    }");
        lines.add("");
        lines.add("    public static void read(" + qualified + " target, " + COMPOUND + " nbt) {");
        for (Field field : fields) {
            String target = "target." + field.setPrefix();
            readField(lines, field, target, "target." + field.get());
        }
        lines.add("    }");
        lines.add("}");
        return lines;
    }

    private static List<String> recordHelper(TypeElement type, List<Field> fields) {
        String qualified = type.getQualifiedName().toString();
        List<String> lines = header(type);
        lines.add("");
        lines.add("    public static " + COMPOUND + " toNbt(" + qualified + " target) {");
        lines.add("        " + COMPOUND + " nbt = new " + COMPOUND + "();");
        for (Field field : fields) {
            writeField(lines, field, "target." + field.get());
        }
        lines.add("        return nbt;");
        lines.add("    }");
        lines.add("");
        lines.add("    public static " + qualified + " fromNbt(" + COMPOUND + " nbt) {");
        List<String> arguments = new ArrayList<>();
        for (Field field : fields) {
            String variable = "value" + arguments.size();
            lines.add("        " + field.type() + " " + variable + " = " + defaultValue(field.type()) + ";");
            readField(lines, field, variable + " = ", variable);
            arguments.add(variable);
        }
        lines.add("        return new " + qualified + "(" + String.join(", ", arguments) + ");");
        lines.add("    }");
        lines.add("}");
        return lines;
    }

    private static List<String> header(TypeElement type) {
        String qualified = type.getQualifiedName().toString();
        int dot = qualified.lastIndexOf('.');
        String packageName = dot < 0 ? "" : qualified.substring(0, dot);
        List<String> lines = new ArrayList<>();
        lines.add("// Generated by NbtSerializableProcessor. Do not edit.");
        if (!packageName.isEmpty()) {
            lines.add("package " + packageName + ";");
            lines.add("");
        }
        String simple = type.getSimpleName() + "Nbt";
        lines.add("public final class " + simple + " {");
        lines.add("    private " + simple + "() {");
        lines.add("    }");
        return lines;
    }

    private static void writeField(List<String> lines, Field field, String source) {
        String key = quote(field.key());
        String indent = "        ";
        String type = field.type().toString();
        switch (field.kind()) {
            case BOOLEAN -> lines.add(indent + "nbt.setBoolean(" + key + ", " + source + ");");
            case BYTE -> lines.add(indent + "nbt.setByte(" + key + ", " + source + ");");
            case SHORT -> lines.add(indent + "nbt.setShort(" + key + ", " + source + ");");
            case INT -> lines.add(indent + "nbt.setInteger(" + key + ", " + source + ");");
            case LONG -> lines.add(indent + "nbt.setLong(" + key + ", " + source + ");");
            case FLOAT -> lines.add(indent + "nbt.setFloat(" + key + ", " + source + ");");
            case DOUBLE -> lines.add(indent + "nbt.setDouble(" + key + ", " + source + ");");
            case BYTE_ARRAY -> lines.add(indent + "nbt.setByteArray(" + key + ", " + source + ");");
            case INT_ARRAY -> lines.add(indent + "nbt.setIntArray(" + key + ", " + source + ");");
            case STRING -> lines.add(indent + "nbt.setString(" + key + ", " + source + ");");
            case UUID -> lines.add(indent + "nbt.setUniqueId(" + key + ", " + source + ");");
            case BLOCK_POS -> lines.add(indent + "nbt.setTag(" + key + ", " + NBT_UTIL
                    + ".createPosTag(" + source + "));");
            case ITEM_STACK -> lines.add(indent + "nbt.setTag(" + key + ", " + source
                    + ".writeToNBT(new " + COMPOUND + "()));");
            case RESOURCE_LOCATION -> lines.add(indent + "nbt.setString(" + key + ", "
                    + source + ".toString());");
            case NBT_COMPOUND -> lines.add(indent + "nbt.setTag(" + key + ", " + source + ");");
            case ENUM -> lines.add(indent + "nbt.setString(" + key + ", " + source + ".name());");
            case INBT -> lines.add(indent + "nbt.setTag(" + key + ", " + source + ".serializeNBT());");
            case NESTED_RECORD -> lines.add(indent + "nbt.setTag(" + key + ", " + nestedHelper(type)
                    + ".toNbt(" + source + "));");
            case NESTED_CLASS -> lines.add(indent + "nbt.setTag(" + key + ", " + nestedHelper(type)
                    + ".write(" + source + ", new " + COMPOUND + "()));");
            case LIST -> {
                String element = listElement(type);
                String variable = "list_" + field.name();
                lines.add(indent + LIST_TAG + " " + variable + " = new " + LIST_TAG + "();");
                lines.add(indent + "for (" + element + " item : " + source + ") {");
                lines.add(indent + "    " + variable + ".appendTag(" + listTag(element, "item") + ");");
                lines.add(indent + "}");
                lines.add(indent + "nbt.setTag(" + key + ", " + variable + ");");
            }
            default -> lines.add(indent + "// Unsupported field " + field.name());
        }
    }

    private static void readField(List<String> lines, Field field, String target, String current) {
        String key = quote(field.key());
        String indent = "        ";
        String type = field.type().toString();
        String check = "nbt.hasKey(" + key + ")";
        String value;
        switch (field.kind()) {
            case BOOLEAN -> value = "nbt.getBoolean(" + key + ")";
            case BYTE -> value = "nbt.getByte(" + key + ")";
            case SHORT -> value = "nbt.getShort(" + key + ")";
            case INT -> value = "nbt.getInteger(" + key + ")";
            case LONG -> value = "nbt.getLong(" + key + ")";
            case FLOAT -> value = "nbt.getFloat(" + key + ")";
            case DOUBLE -> value = "nbt.getDouble(" + key + ")";
            case BYTE_ARRAY -> value = "nbt.getByteArray(" + key + ")";
            case INT_ARRAY -> value = "nbt.getIntArray(" + key + ")";
            case STRING -> value = "nbt.getString(" + key + ")";
            case UUID -> {
                check = "nbt.hasUniqueId(" + key + ")";
                value = "nbt.getUniqueId(" + key + ")";
            }
            case BLOCK_POS -> value = NBT_UTIL + ".getPosFromTag(nbt.getCompoundTag(" + key + "))";
            case ITEM_STACK -> value = "new " + ITEM_STACK + "(nbt.getCompoundTag(" + key + "))";
            case RESOURCE_LOCATION -> value = "new " + RESOURCE_LOCATION
                    + "(nbt.getString(" + key + "))";
            case NBT_COMPOUND -> value = "nbt.getCompoundTag(" + key + ")";
            case ENUM -> {
                lines.add(indent + "if (" + check + ") {");
                lines.add(indent + "    try {");
                lines.add(indent + "        " + target + type + ".valueOf(nbt.getString(" + key + "));");
                lines.add(indent + "    } catch (IllegalArgumentException ignored) {");
                lines.add(indent + "        // Keep the current value for an unknown enum constant.");
                lines.add(indent + "    }");
                lines.add(indent + "}");
                return;
            }
            case INBT -> {
                lines.add(indent + "if (" + check + ") {");
                lines.add(indent + "    " + current + ".deserializeNBT(nbt.getCompoundTag(" + key + "));");
                lines.add(indent + "}");
                return;
            }
            case NESTED_RECORD -> value = nestedHelper(type) + ".fromNbt(nbt.getCompoundTag(" + key + "))";
            case NESTED_CLASS -> {
                lines.add(indent + "if (" + check + ") {");
                lines.add(indent + "    " + nestedHelper(type) + ".read(" + current
                        + ", nbt.getCompoundTag(" + key + "));");
                lines.add(indent + "}");
                return;
            }
            case LIST -> {
                readList(lines, field, target, key);
                return;
            }
            default -> {
                return;
            }
        }
        if (field.optional()) {
            lines.add(indent + "if (" + check + ") {");
            lines.add(indent + "    " + target + value + ";");
            lines.add(indent + "}");
        } else {
            lines.add(indent + target + value + ";");
        }
    }

    private static void readList(List<String> lines, Field field, String target, String key) {
        String element = listElement(field.type().toString());
        String indent = "        ";
        String variable = "loaded_" + field.name();
        lines.add(indent + "if (nbt.hasKey(" + key + ")) {");
        lines.add(indent + "    java.util.List<" + element + "> " + variable
                + " = new java.util.ArrayList<>();");
        lines.add(indent + "    " + LIST_TAG + " source = nbt.getTagList(" + key + ", "
                + tagId(element) + ");");
        lines.add(indent + "    for (int i = 0; i < source.tagCount(); i++) {");
        String item = listRead(element, "source", "i");
        if (item != null) {
            lines.add(indent + "        " + variable + ".add(" + item + ");");
        }
        lines.add(indent + "    }");
        lines.add(indent + "    " + target + variable + ";");
        lines.add(indent + "}");
    }

    private static String nestedHelper(String type) {
        int dot = type.lastIndexOf('.');
        String simple = (dot < 0 ? type : type.substring(dot + 1)) + "Nbt";
        return dot < 0 ? simple : type.substring(0, dot) + "." + simple;
    }

    private static String listElement(String type) {
        int open = type.indexOf('<');
        int close = type.lastIndexOf('>');
        return open >= 0 && close > open ? type.substring(open + 1, close) : "java.lang.Object";
    }

    private static String normalize(String element) {
        return switch (element) {
            case "java.lang.Boolean" -> "boolean";
            case "java.lang.Byte" -> "byte";
            case "java.lang.Short" -> "short";
            case "java.lang.Integer" -> "int";
            case "java.lang.Long" -> "long";
            case "java.lang.Float" -> "float";
            case "java.lang.Double" -> "double";
            default -> element;
        };
    }

    private static String listTag(String element, String variable) {
        return switch (normalize(element)) {
            case "boolean" -> "new net.minecraft.nbt.NBTTagByte((byte) (" + variable + " ? 1 : 0))";
            case "byte" -> "new net.minecraft.nbt.NBTTagByte(" + variable + ")";
            case "short" -> "new net.minecraft.nbt.NBTTagShort(" + variable + ")";
            case "int" -> "new net.minecraft.nbt.NBTTagInt(" + variable + ")";
            case "long" -> "new net.minecraft.nbt.NBTTagLong(" + variable + ")";
            case "float" -> "new net.minecraft.nbt.NBTTagFloat(" + variable + ")";
            case "double" -> "new net.minecraft.nbt.NBTTagDouble(" + variable + ")";
            case "java.lang.String" -> "new net.minecraft.nbt.NBTTagString(" + variable + ")";
            default -> "new " + COMPOUND + "()";
        };
    }

    private static String listRead(String element, String list, String index) {
        return switch (normalize(element)) {
            case "boolean" -> "((net.minecraft.nbt.NBTPrimitive) " + list + ".get(" + index
                    + ")).getByte() != 0";
            case "byte" -> "((net.minecraft.nbt.NBTPrimitive) " + list + ".get(" + index
                    + ")).getByte()";
            case "short" -> "((net.minecraft.nbt.NBTPrimitive) " + list + ".get(" + index
                    + ")).getShort()";
            case "int" -> list + ".getIntAt(" + index + ")";
            case "long" -> "((net.minecraft.nbt.NBTPrimitive) " + list + ".get(" + index
                    + ")).getLong()";
            case "float" -> list + ".getFloatAt(" + index + ")";
            case "double" -> list + ".getDoubleAt(" + index + ")";
            case "java.lang.String" -> list + ".getStringTagAt(" + index + ")";
            default -> null;
        };
    }

    private static int tagId(String element) {
        return switch (normalize(element)) {
            case "boolean", "byte" -> 1;
            case "short" -> 2;
            case "int" -> 3;
            case "long" -> 4;
            case "float" -> 5;
            case "double" -> 6;
            case "java.lang.String" -> 8;
            default -> 10;
        };
    }

    private static String defaultValue(TypeMirror type) {
        return switch (type.getKind()) {
            case BOOLEAN -> "false";
            case BYTE -> "(byte) 0";
            case SHORT -> "(short) 0";
            case INT -> "0";
            case LONG -> "0L";
            case FLOAT -> "0.0F";
            case DOUBLE -> "0.0D";
            case CHAR -> "'\\0'";
            default -> "null";
        };
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private void write(String qualifiedName, List<String> lines, Element originating) throws IOException {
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
