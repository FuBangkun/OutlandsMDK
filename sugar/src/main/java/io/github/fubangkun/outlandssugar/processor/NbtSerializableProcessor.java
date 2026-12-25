package io.github.fubangkun.outlandssugar.processor;

import io.github.fubangkun.outlandssugar.nbt.EnumFormat;
import io.github.fubangkun.outlandssugar.nbt.NbtField;
import io.github.fubangkun.outlandssugar.nbt.NbtIgnore;
import io.github.fubangkun.outlandssugar.nbt.NbtSerializable;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;

/**
 * Generates NBT helpers for {@link NbtSerializable} classes and records in the same package.
 *
 * <p>The helper lives beside the annotated type so package-private and protected fields can be
 * accessed without widening them. Private fields require matching accessors. Final fields are only
 * accepted when they implement {@code INBTSerializable}, which is populated in place. Serialized
 * fields are collected across the whole superclass hierarchy; a subclass field with the same NBT
 * key overrides the inherited one.
 */
@SupportedAnnotationTypes({
    "io.github.fubangkun.outlandssugar.nbt.NbtSerializable",
    "io.github.fubangkun.outlandssugar.nbt.NbtField",
    "io.github.fubangkun.outlandssugar.nbt.NbtIgnore"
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
    private static final String MAP = "java.util.Map";

    /** Adds a field, replacing any existing entry with the same NBT key (subclass wins). */
    private static void addUnique(List<Field> fields, Field field) {
        fields.removeIf(existing -> existing.key().equals(field.key()));
        fields.add(field);
    }

    private static String capitalize(String name) {
        return name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static String getterHint(String name, TypeMirror type) {
        return type.getKind() == TypeKind.BOOLEAN
                ? "is" + capitalize(name)
                : "get" + capitalize(name);
    }

    private static boolean isSupportedListKind(Kind kind) {
        return switch (kind) {
            case BOOLEAN,
                    BYTE,
                    SHORT,
                    INT,
                    LONG,
                    FLOAT,
                    DOUBLE,
                    STRING,
                    ITEM_STACK,
                    BLOCK_POS,
                    NESTED_RECORD,
                    NESTED_CLASS,
                    INBT ->
                    true;
            default -> false;
        };
    }

    private static boolean isSupportedMapKind(Kind kind) {
        return switch (kind) {
            case BOOLEAN,
                    BYTE,
                    SHORT,
                    INT,
                    LONG,
                    FLOAT,
                    DOUBLE,
                    STRING,
                    UUID,
                    ITEM_STACK,
                    BLOCK_POS,
                    NESTED_RECORD,
                    NESTED_CLASS,
                    INBT,
                    NBT_COMPOUND ->
                    true;
            default -> false;
        };
    }

    private static boolean isReferenceType(TypeMirror type) {
        return !type.getKind().isPrimitive();
    }

    private static int expectedTagId(Kind kind) {
        return switch (kind) {
            case BOOLEAN, BYTE -> 1;
            case SHORT -> 2;
            case INT -> 3;
            case LONG -> 4;
            case FLOAT -> 5;
            case DOUBLE -> 6;
            case BYTE_ARRAY -> 7;
            case STRING, RESOURCE_LOCATION -> 8;
            case LIST -> 9;
            case INT_ARRAY -> 11;
            default -> 10;
        };
    }

    private static int tagId(Kind kind) {
        return switch (kind) {
            case BOOLEAN, BYTE -> 1;
            case SHORT -> 2;
            case INT -> 3;
            case LONG -> 4;
            case FLOAT -> 5;
            case DOUBLE -> 6;
            case STRING -> 8;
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
            boolean[] error = {false};
            List<Field> fields = collect(type, messager, error);
            if (error[0] || fields == null) {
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
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Failed to generate NBT helper: " + exception.getMessage(),
                        type);
            }
        }
        return true;
    }

    private List<Field> collect(TypeElement type, Messager messager, boolean[] error) {
        boolean record = type.getKind() == ElementKind.RECORD;
        String targetPackage = packageOf(type);
        List<Field> fields = new ArrayList<>();
        if (record) {
            boolean optIn = type.getAnnotation(NbtSerializable.class).optIn();
            for (Element candidate : type.getRecordComponents()) {
                Field field = toField(candidate, true, optIn, type, targetPackage, messager, error);
                if (error[0]) {
                    return null;
                }
                if (field != null) {
                    addUnique(fields, field);
                }
            }
            return fields;
        }

        // Build root-to-leaf hierarchy so subclass fields can override inherited keys.
        List<TypeElement> chain = new ArrayList<>();
        TypeElement current = type;
        while (current != null) {
            chain.add(current);
            TypeMirror superclass = current.getSuperclass();
            if (superclass.getKind() == TypeKind.NONE) {
                break;
            }
            Element superElement = processingEnv.getTypeUtils().asElement(superclass);
            if (!(superElement instanceof TypeElement superType)
                    || superType.getQualifiedName().contentEquals("java.lang.Object")) {
                break;
            }
            current = superType;
        }
        boolean rootOptIn = type.getAnnotation(NbtSerializable.class).optIn();
        for (int i = chain.size() - 1; i >= 0; i--) {
            TypeElement level = chain.get(i);
            NbtSerializable annotation = level.getAnnotation(NbtSerializable.class);
            boolean levelOptIn = annotation == null ? rootOptIn : annotation.optIn();
            for (Element candidate : level.getEnclosedElements()) {
                if (candidate.getKind() != ElementKind.FIELD) {
                    continue;
                }
                Field field =
                        toField(
                                candidate,
                                false,
                                levelOptIn,
                                level,
                                targetPackage,
                                messager,
                                error);
                if (error[0]) {
                    return null;
                }
                if (field != null) {
                    addUnique(fields, field);
                }
            }
        }
        return fields;
    }

    private Field toField(
            Element candidate,
            boolean component,
            boolean optIn,
            TypeElement declaring,
            String targetPackage,
            Messager messager,
            boolean[] error) {
        if (!component) {
            Set<Modifier> modifiers = candidate.getModifiers();
            if (modifiers.contains(Modifier.STATIC)
                    || modifiers.contains(Modifier.TRANSIENT)
                    || candidate.getAnnotation(NbtIgnore.class) != null) {
                return null;
            }
            if (optIn && candidate.getAnnotation(NbtField.class) == null) {
                return null;
            }
        }
        NbtField annotation = candidate.getAnnotation(NbtField.class);
        String name = candidate.getSimpleName().toString();
        String key =
                annotation != null && !annotation.value().isBlank() ? annotation.value() : name;
        boolean optional = annotation == null || annotation.optional();
        EnumFormat enumFormat = annotation == null ? EnumFormat.NAME : annotation.enumFormat();
        TypeMirror fieldType = candidate.asType();
        Kind kind = kind(fieldType);
        if (kind == Kind.UNSUPPORTED) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR, "Unsupported NBT field type: " + fieldType, candidate);
            error[0] = true;
            return null;
        }

        TypeMirror contentElement = contentType(fieldType, kind);
        Kind contentKind = contentElement == null ? Kind.UNSUPPORTED : kind(contentElement);
        if (kind == Kind.LIST) {
            if (contentElement == null
                    || contentKind == Kind.UNSUPPORTED
                    || !isSupportedListKind(contentKind)) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Unsupported NBT List element type in field '" + name + "': " + fieldType,
                        candidate);
                error[0] = true;
                return null;
            }
        } else if (kind == Kind.MAP) {
            if (!hasStringMapKeys(fieldType)
                    || contentElement == null
                    || contentKind == Kind.UNSUPPORTED
                    || !isSupportedMapKind(contentKind)) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Unsupported NBT Map type (String keys and supported values required) in field '"
                                + name
                                + "': "
                                + fieldType,
                        candidate);
                error[0] = true;
                return null;
            }
        }

        boolean crossPackage = !targetPackage.equals(packageOf(declaring));
        String get = name;
        String setPrefix = name + " = ";
        String setSuffix = "";
        boolean inPlace = false;
        if (component) {
            get = name + "()";
            if (kind == Kind.INBT) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "INBTSerializable record components cannot be deserialized in place. "
                                + "Use a class with a final field instead.",
                        candidate);
                error[0] = true;
                return null;
            }
        } else {
            VariableElement field = (VariableElement) candidate;
            Set<Modifier> modifiers = field.getModifiers();
            boolean isPrivate = modifiers.contains(Modifier.PRIVATE);
            boolean isFinal = modifiers.contains(Modifier.FINAL);
            boolean inaccessible =
                    isPrivate || (crossPackage && !modifiers.contains(Modifier.PUBLIC));
            if (inaccessible) {
                if (isFinal && kind != Kind.INBT) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Final field '"
                                    + name
                                    + "' cannot be deserialized. Remove final, add "
                                    + "@NbtIgnore, or implement INBTSerializable<NBTTagCompound> "
                                    + "for in-place loading.",
                            candidate);
                    error[0] = true;
                    return null;
                }
                String getter = getterName(declaring, name, fieldType, crossPackage);
                String setter =
                        isFinal ? getter : setterName(declaring, name, fieldType, crossPackage);
                if (getter == null || setter == null) {
                    if (isPrivate) {
                        messager.printMessage(
                                Diagnostic.Kind.ERROR,
                                "Private field '"
                                        + name
                                        + "' needs "
                                        + getterHint(name, fieldType)
                                        + "() and set"
                                        + capitalize(name)
                                        + "(...) in "
                                        + declaring.getQualifiedName()
                                        + ", or must be package-private.",
                                candidate);
                    } else {
                        messager.printMessage(
                                Diagnostic.Kind.ERROR,
                                "Inherited field '"
                                        + name
                                        + "' in "
                                        + declaring.getQualifiedName()
                                        + " is not accessible from package '"
                                        + targetPackage
                                        + "' (protected/package-private). Make it public or provide public accessors.",
                                candidate);
                    }
                    error[0] = true;
                    return null;
                }
                get = getter + "()";
                if (isFinal) {
                    inPlace = true;
                    setPrefix = "";
                    setSuffix = "";
                } else {
                    setPrefix = setter + "(";
                    setSuffix = ")";
                }
            } else if (isFinal) {
                if (kind != Kind.INBT) {
                    messager.printMessage(
                            Diagnostic.Kind.ERROR,
                            "Final field '"
                                    + name
                                    + "' cannot be deserialized. Remove final, add "
                                    + "@NbtIgnore, or implement INBTSerializable<NBTTagCompound> "
                                    + "for in-place loading.",
                            candidate);
                    error[0] = true;
                    return null;
                }
                inPlace = true;
                setPrefix = "";
                setSuffix = "";
            }
        }
        return new Field(
                name,
                key,
                optional,
                enumFormat,
                fieldType,
                kind,
                contentElement,
                contentKind,
                get,
                setPrefix,
                setSuffix,
                inPlace);
    }

    private String getterName(
            TypeElement type, String name, TypeMirror fieldType, boolean crossPackage) {
        for (String candidate : new String[] {"get" + capitalize(name), "is" + capitalize(name)}) {
            for (ExecutableElement method :
                    ElementFilter.methodsIn(processingEnv.getElementUtils().getAllMembers(type))) {
                if (method.getSimpleName().contentEquals(candidate)
                        && method.getParameters().isEmpty()
                        && !method.getModifiers().contains(Modifier.PRIVATE)
                        && (!crossPackage || method.getModifiers().contains(Modifier.PUBLIC))
                        && processingEnv
                                .getTypeUtils()
                                .isSameType(
                                        processingEnv
                                                .getTypeUtils()
                                                .erasure(method.getReturnType()),
                                        processingEnv.getTypeUtils().erasure(fieldType))) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private String setterName(
            TypeElement type, String name, TypeMirror fieldType, boolean crossPackage) {
        String candidate = "set" + capitalize(name);
        for (ExecutableElement method :
                ElementFilter.methodsIn(processingEnv.getElementUtils().getAllMembers(type))) {
            if (method.getSimpleName().contentEquals(candidate)
                    && method.getParameters().size() == 1
                    && !method.getModifiers().contains(Modifier.PRIVATE)
                    && (!crossPackage || method.getModifiers().contains(Modifier.PUBLIC))
                    && processingEnv
                            .getTypeUtils()
                            .isSameType(
                                    processingEnv
                                            .getTypeUtils()
                                            .erasure(method.getParameters().getFirst().asType()),
                                    processingEnv.getTypeUtils().erasure(fieldType))) {
                return candidate;
            }
        }
        return null;
    }

    private String packageOf(TypeElement type) {
        return processingEnv.getElementUtils().getPackageOf(type).getQualifiedName().toString();
    }

    private boolean hasStringMapKeys(TypeMirror type) {
        if (type.getKind() != TypeKind.DECLARED) {
            return false;
        }
        List<? extends TypeMirror> args = ((DeclaredType) type).getTypeArguments();
        return args.size() >= 2 && "java.lang.String".equals(args.getFirst().toString());
    }

    /** Returns the List element / Map value type mirror, or null for other kinds. */
    private TypeMirror contentType(TypeMirror type, Kind kind) {
        if ((kind != Kind.LIST && kind != Kind.MAP) || type.getKind() != TypeKind.DECLARED) {
            return null;
        }
        DeclaredType declared = (DeclaredType) type;
        List<? extends TypeMirror> args = declared.getTypeArguments();
        if (kind == Kind.LIST) {
            return args.isEmpty() ? null : args.getFirst();
        }
        return args.size() < 2 ? null : args.get(1); // Map<String, V> -> V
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
                yield component.getKind() == TypeKind.BYTE
                        ? Kind.BYTE_ARRAY
                        : component.getKind() == TypeKind.INT ? Kind.INT_ARRAY : Kind.UNSUPPORTED;
            }
            case DECLARED -> {
                TypeElement element = (TypeElement) ((DeclaredType) type).asElement();
                String qualified = element.getQualifiedName().toString();
                if ("java.lang.String".equals(qualified)) {
                    yield Kind.STRING;
                }
                if ("java.lang.Boolean".equals(qualified)) {
                    yield Kind.BOOLEAN;
                }
                if ("java.lang.Byte".equals(qualified)) {
                    yield Kind.BYTE;
                }
                if ("java.lang.Short".equals(qualified)) {
                    yield Kind.SHORT;
                }
                if ("java.lang.Integer".equals(qualified)) {
                    yield Kind.INT;
                }
                if ("java.lang.Long".equals(qualified)) {
                    yield Kind.LONG;
                }
                if ("java.lang.Float".equals(qualified)) {
                    yield Kind.FLOAT;
                }
                if ("java.lang.Double".equals(qualified)) {
                    yield Kind.DOUBLE;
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
                            ? Kind.NESTED_RECORD
                            : Kind.NESTED_CLASS;
                }
                TypeElement list = elements.getTypeElement(LIST);
                if (list != null
                        && types.isSubtype(types.erasure(type), types.erasure(list.asType()))) {
                    yield Kind.LIST;
                }
                TypeElement map = elements.getTypeElement(MAP);
                if (map != null
                        && types.isSubtype(types.erasure(type), types.erasure(map.asType()))) {
                    yield Kind.MAP;
                }
                yield Kind.UNSUPPORTED;
            }
            default -> Kind.UNSUPPORTED;
        };
    }

    private boolean isInbt(TypeMirror type) {
        Types types = processingEnv.getTypeUtils();
        TypeElement target = processingEnv.getElementUtils().getTypeElement(INBT);
        return target != null
                && types.isSubtype(types.erasure(type), types.erasure(target.asType()));
    }

    private List<String> classHelper(TypeElement type, List<Field> fields) {
        String qualified = type.getQualifiedName().toString();
        List<String> lines = header(type);
        lines.add("");
        lines.add(
                "    public static "
                        + COMPOUND
                        + " write("
                        + qualified
                        + " target, "
                        + COMPOUND
                        + " nbt) {");
        for (Field field : fields) {
            writeField(lines, field, "target." + field.get());
        }
        lines.add("        return nbt;");
        lines.add("    }");
        lines.add("");
        lines.add("    public static void read(" + qualified + " target, " + COMPOUND + " nbt) {");
        for (Field field : fields) {
            String target = "target." + field.setPrefix();
            readField(lines, field, target, "target." + field.get(), field.setSuffix());
        }
        lines.add("    }");
        lines.add("}");
        return lines;
    }

    private List<String> recordHelper(TypeElement type, List<Field> fields) {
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
            lines.add(
                    "        "
                            + field.type()
                            + " "
                            + variable
                            + " = "
                            + defaultValue(field.type())
                            + ";");
            readField(lines, field, variable + " = ", variable, "");
            arguments.add(variable);
        }
        lines.add("        return new " + qualified + "(" + String.join(", ", arguments) + ");");
        lines.add("    }");
        lines.add("}");
        return lines;
    }

    private List<String> header(TypeElement type) {
        String packageName =
                processingEnv.getElementUtils().getPackageOf(type).getQualifiedName().toString();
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

    private void writeField(List<String> lines, Field field, String source) {
        String key = quote(field.key());
        String indent = "        ";
        switch (field.kind()) {
            case LIST -> {
                writeList(lines, field, source);
                return;
            }
            case MAP -> {
                writeMap(lines, field, source);
                return;
            }
            case ENUM -> {
                if (field.enumFormat() == EnumFormat.ORDINAL) {
                    lines.add(
                            indent
                                    + "nbt.setInteger("
                                    + key
                                    + ", "
                                    + source
                                    + " == null ? -1 : "
                                    + source
                                    + ".ordinal());");
                } else {
                    lines.add(
                            indent
                                    + "nbt.setString("
                                    + key
                                    + ", "
                                    + source
                                    + " == null ? \"\" : "
                                    + source
                                    + ".name());");
                }
                return;
            }
            default -> {}
        }
        String statement =
                switch (field.kind()) {
                    case BOOLEAN -> "nbt.setBoolean(" + key + ", " + source + ");";
                    case BYTE -> "nbt.setByte(" + key + ", " + source + ");";
                    case SHORT -> "nbt.setShort(" + key + ", " + source + ");";
                    case INT -> "nbt.setInteger(" + key + ", " + source + ");";
                    case LONG -> "nbt.setLong(" + key + ", " + source + ");";
                    case FLOAT -> "nbt.setFloat(" + key + ", " + source + ");";
                    case DOUBLE -> "nbt.setDouble(" + key + ", " + source + ");";
                    case BYTE_ARRAY -> "nbt.setByteArray(" + key + ", " + source + ");";
                    case INT_ARRAY -> "nbt.setIntArray(" + key + ", " + source + ");";
                    case STRING -> "nbt.setString(" + key + ", " + source + ");";
                    case UUID -> "nbt.setUniqueId(" + key + ", " + source + ");";
                    case BLOCK_POS ->
                            "nbt.setTag("
                                    + key
                                    + ", "
                                    + NBT_UTIL
                                    + ".createPosTag("
                                    + source
                                    + "));";
                    case ITEM_STACK ->
                            "nbt.setTag("
                                    + key
                                    + ", "
                                    + source
                                    + ".writeToNBT(new "
                                    + COMPOUND
                                    + "()));";
                    case RESOURCE_LOCATION ->
                            "nbt.setString(" + key + ", " + source + ".toString());";
                    case NBT_COMPOUND -> "nbt.setTag(" + key + ", " + source + ");";
                    case INBT -> "nbt.setTag(" + key + ", " + source + ".serializeNBT());";
                    case NESTED_RECORD ->
                            "nbt.setTag("
                                    + key
                                    + ", "
                                    + nestedHelper(field.type())
                                    + ".toNbt("
                                    + source
                                    + "));";
                    case NESTED_CLASS ->
                            "nbt.setTag("
                                    + key
                                    + ", "
                                    + nestedHelper(field.type())
                                    + ".write("
                                    + source
                                    + ", new "
                                    + COMPOUND
                                    + "()));";
                    default -> null;
                };
        if (statement == null) {
            return;
        }
        if (isReferenceType(field.type())) {
            lines.add(indent + "if (" + source + " != null) {");
            lines.add(indent + "    " + statement);
            lines.add(indent + "}");
        } else {
            lines.add(indent + statement);
        }
    }

    private void readField(
            List<String> lines, Field field, String target, String current, String suffix) {
        String key = quote(field.key());
        String indent = "        ";
        String check = "nbt.hasKey(" + key + ", " + expectedTagId(field.kind()) + ")";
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
            case BLOCK_POS -> {
                lines.add(indent + "if (nbt.hasKey(" + key + ", 10)) {");
                lines.add(
                        indent
                                + "    "
                                + target
                                + NBT_UTIL
                                + ".getPosFromTag(nbt.getCompoundTag("
                                + key
                                + "))"
                                + suffix
                                + ";");
                lines.add(indent + "}");
                return;
            }
            case ITEM_STACK -> {
                lines.add(indent + "if (nbt.hasKey(" + key + ", 10)) {");
                lines.add(
                        indent
                                + "    "
                                + target
                                + "new "
                                + ITEM_STACK
                                + "(nbt.getCompoundTag("
                                + key
                                + "))"
                                + suffix
                                + ";");
                lines.add(indent + "}");
                return;
            }
            case RESOURCE_LOCATION ->
                    value = "new " + RESOURCE_LOCATION + "(nbt.getString(" + key + "))";
            case NBT_COMPOUND -> {
                lines.add(indent + "if (nbt.hasKey(" + key + ", 10)) {");
                lines.add(
                        indent
                                + "    "
                                + target
                                + "nbt.getCompoundTag("
                                + key
                                + ")"
                                + suffix
                                + ";");
                lines.add(indent + "}");
                return;
            }
            case ENUM -> {
                String type = field.type().toString();
                lines.add(
                        indent
                                + "if (nbt.hasKey("
                                + key
                                + ", "
                                + (field.enumFormat() == EnumFormat.ORDINAL ? 3 : 8)
                                + ")) {");
                if (field.enumFormat() == EnumFormat.ORDINAL) {
                    lines.add(indent + "    int ordinal = nbt.getInteger(" + key + ");");
                    lines.add(indent + "    " + type + "[] values = " + type + ".values();");
                    lines.add(indent + "    if (ordinal >= 0 && ordinal < values.length) {");
                    lines.add(indent + "        " + target + "values[ordinal]" + suffix + ";");
                    lines.add(indent + "    }");
                } else {
                    lines.add(indent + "    try {");
                    lines.add(
                            indent
                                    + "        "
                                    + target
                                    + type
                                    + ".valueOf(nbt.getString("
                                    + key
                                    + "))"
                                    + suffix
                                    + ";");
                    lines.add(indent + "    } catch (IllegalArgumentException e) {");
                    lines.add(
                            indent
                                    + "        // Keep the current value for an unknown enum constant.");
                    lines.add(indent + "    }");
                }
                lines.add(indent + "}");
                return;
            }
            case INBT -> {
                lines.add(indent + "if (" + current + " != null && nbt.hasKey(" + key + ", 10)) {");
                lines.add(
                        indent
                                + "    "
                                + current
                                + ".deserializeNBT(nbt.getCompoundTag("
                                + key
                                + "));");
                lines.add(indent + "}");
                return;
            }
            case NESTED_RECORD -> {
                lines.add(indent + "if (nbt.hasKey(" + key + ", 10)) {");
                lines.add(
                        indent
                                + "    "
                                + target
                                + nestedHelper(field.type())
                                + ".fromNbt(nbt.getCompoundTag("
                                + key
                                + "))"
                                + suffix
                                + ";");
                lines.add(indent + "}");
                return;
            }
            case NESTED_CLASS -> {
                lines.add(indent + "if (" + current + " != null && nbt.hasKey(" + key + ", 10)) {");
                lines.add(
                        indent
                                + "    "
                                + nestedHelper(field.type())
                                + ".read("
                                + current
                                + ", nbt.getCompoundTag("
                                + key
                                + "));");
                lines.add(indent + "}");
                return;
            }
            case LIST -> {
                readList(lines, field, target, key, suffix);
                return;
            }
            case MAP -> {
                readMap(lines, field, target, key, suffix);
                return;
            }
            default -> {
                return;
            }
        }
        if (field.optional()) {
            lines.add(indent + "if (" + check + ") {");
            lines.add(indent + "    " + target + value + suffix + ";");
            lines.add(indent + "}");
        } else {
            lines.add(indent + target + value + suffix + ";");
        }
    }

    private void writeList(List<String> lines, Field field, String source) {
        String key = quote(field.key());
        String indent = "        ";
        String element =
                field.contentElement() == null
                        ? "java.lang.Object"
                        : field.contentElement().toString();
        String variable = "list_" + field.name();
        lines.add(indent + LIST_TAG + " " + variable + " = new " + LIST_TAG + "();");
        lines.add(indent + "if (" + source + " != null) {");
        lines.add(indent + "    for (" + element + " item : " + source + ") {");
        lines.add(indent + "        if (item == null) continue;");
        if (field.contentKind() == Kind.INBT) {
            lines.add(indent + "        " + variable + ".appendTag(item.serializeNBT());");
        } else {
            lines.add(
                    indent
                            + "        "
                            + variable
                            + ".appendTag("
                            + compoundTag(field.contentKind(), field.contentElement(), "item")
                            + ");");
        }
        lines.add(indent + "    }");
        lines.add(indent + "}");
        lines.add(indent + "nbt.setTag(" + key + ", " + variable + ");");
    }

    private void readList(
            List<String> lines, Field field, String target, String key, String suffix) {
        String element =
                field.contentElement() == null
                        ? "java.lang.Object"
                        : field.contentElement().toString();
        String indent = "        ";
        String variable = "loaded_" + field.name();
        int tagId = tagId(field.contentKind());
        lines.add(indent + "if (nbt.hasKey(" + key + ", 9)) {");
        lines.add(indent + "    net.minecraft.nbt.NBTBase rawList = nbt.getTag(" + key + ");");
        lines.add(
                indent
                        + "    if (rawList instanceof "
                        + LIST_TAG
                        + " source"
                        + " && (source.tagCount() == 0 || source.getTagType() == "
                        + tagId
                        + ")) {");
        lines.add(
                indent
                        + "        java.util.List<"
                        + element
                        + "> "
                        + variable
                        + " = new java.util.ArrayList<>();");
        lines.add(indent + "        for (int i = 0; i < source.tagCount(); i++) {");
        if (field.contentKind() == Kind.NESTED_CLASS || field.contentKind() == Kind.INBT) {
            lines.add(
                    indent
                            + "            if (!(source.get(i) instanceof "
                            + COMPOUND
                            + " tag)) continue;");
            lines.add(indent + "            " + element + " nested = new " + element + "();");
            if (field.contentKind() == Kind.NESTED_CLASS) {
                lines.add(
                        indent
                                + "            "
                                + nestedHelper(field.contentElement())
                                + ".read(nested, tag);");
            } else {
                lines.add(indent + "            nested.deserializeNBT(tag);");
            }
            lines.add(indent + "            " + variable + ".add(nested);");
        } else {
            String read = primitiveRead(field.contentKind(), field.contentElement(), "source", "i");
            if (read != null) {
                lines.add(indent + "            " + variable + ".add(" + read + ");");
            }
        }
        lines.add(indent + "        }");
        lines.add(indent + "        " + target + variable + suffix + ";");
        lines.add(indent + "    }");
        lines.add(indent + "}");
    }

    private void writeMap(List<String> lines, Field field, String source) {
        String key = quote(field.key());
        String indent = "        ";
        String value =
                field.contentElement() == null
                        ? "java.lang.Object"
                        : field.contentElement().toString();
        String variable = "map_" + field.name();
        lines.add(indent + COMPOUND + " " + variable + " = new " + COMPOUND + "();");
        lines.add(indent + "if (" + source + " != null) {");
        lines.add(
                indent
                        + "    for (java.util.Map.Entry<String, "
                        + value
                        + "> entry : "
                        + source
                        + ".entrySet()) {");
        lines.add(
                indent
                        + "        if (entry.getKey() == null || entry.getValue() == null) continue;");
        String setter =
                mapSet(
                        field.contentKind(),
                        field.contentElement(),
                        variable,
                        "entry.getKey()",
                        "entry.getValue()");
        if (setter == null) {
            throw new IllegalStateException(
                    "Unsupported NBT map value kind: " + field.contentKind());
        }
        lines.add(indent + "        " + setter + ";");
        lines.add(indent + "    }");
        lines.add(indent + "}");
        lines.add(indent + "nbt.setTag(" + key + ", " + variable + ");");
    }

    private void readMap(
            List<String> lines, Field field, String target, String key, String suffix) {
        String value =
                field.contentElement() == null
                        ? "java.lang.Object"
                        : field.contentElement().toString();
        String indent = "        ";
        String variable = "loaded_" + field.name();
        lines.add(indent + "if (nbt.hasKey(" + key + ", 10)) {");
        lines.add(
                indent
                        + "    java.util.Map<String, "
                        + value
                        + "> "
                        + variable
                        + " = new java.util.HashMap<>();");
        lines.add(indent + "    " + COMPOUND + " source = nbt.getCompoundTag(" + key + ");");
        lines.add(indent + "    for (String mapKey : source.getKeySet()) {");
        if (field.contentKind() == Kind.NESTED_CLASS || field.contentKind() == Kind.INBT) {
            lines.add(indent + "        if (!source.hasKey(mapKey, 10)) continue;");
            lines.add(indent + "        " + COMPOUND + " tag = source.getCompoundTag(mapKey);");
            lines.add(indent + "        " + value + " nested = new " + value + "();");
            if (field.contentKind() == Kind.NESTED_CLASS) {
                lines.add(
                        indent
                                + "        "
                                + nestedHelper(field.contentElement())
                                + ".read(nested, tag);");
            } else {
                lines.add(indent + "        nested.deserializeNBT(tag);");
            }
            lines.add(indent + "        " + variable + ".put(mapKey, nested);");
        } else {
            if (field.contentKind() == Kind.UUID) {
                lines.add(indent + "        if (!source.hasUniqueId(mapKey)) continue;");
            } else {
                lines.add(
                        indent
                                + "        if (!source.hasKey(mapKey, "
                                + expectedTagId(field.contentKind())
                                + ")) continue;");
            }
            String read = mapGet(field.contentKind(), field.contentElement(), "source", "mapKey");
            if (read == null) {
                throw new IllegalStateException(
                        "Unsupported NBT map read kind: " + field.contentKind());
            }
            lines.add(indent + "        " + variable + ".put(mapKey, " + read + ");");
        }
        lines.add(indent + "    }");
        lines.add(indent + "    " + target + variable + suffix + ";");
        lines.add(indent + "}");
    }

    /** Returns a compound tag expression for a list element (used for non-INBT kinds). */
    private String compoundTag(Kind kind, TypeMirror type, String source) {
        return switch (kind) {
            case BOOLEAN -> "new net.minecraft.nbt.NBTTagByte((byte) (" + source + " ? 1 : 0))";
            case BYTE -> "new net.minecraft.nbt.NBTTagByte(" + source + ")";
            case SHORT -> "new net.minecraft.nbt.NBTTagShort(" + source + ")";
            case INT -> "new net.minecraft.nbt.NBTTagInt(" + source + ")";
            case LONG -> "new net.minecraft.nbt.NBTTagLong(" + source + ")";
            case FLOAT -> "new net.minecraft.nbt.NBTTagFloat(" + source + ")";
            case DOUBLE -> "new net.minecraft.nbt.NBTTagDouble(" + source + ")";
            case STRING -> "new net.minecraft.nbt.NBTTagString(" + source + ")";
            case ITEM_STACK -> source + ".writeToNBT(new " + COMPOUND + "())";
            case BLOCK_POS -> NBT_UTIL + ".createPosTag(" + source + ")";
            case NESTED_RECORD -> nestedHelper(type) + ".toNbt(" + source + ")";
            case NESTED_CLASS ->
                    nestedHelper(type) + ".write(" + source + ", new " + COMPOUND + "())";
            default ->
                    throw new IllegalStateException("Unsupported NBT list element kind: " + kind);
        };
    }

    private String primitiveRead(Kind kind, TypeMirror type, String list, String index) {
        return switch (kind) {
            case BOOLEAN ->
                    "((net.minecraft.nbt.NBTPrimitive) "
                            + list
                            + ".get("
                            + index
                            + ")).getByte() != 0";
            case BYTE ->
                    "((net.minecraft.nbt.NBTPrimitive) " + list + ".get(" + index + ")).getByte()";
            case SHORT ->
                    "((net.minecraft.nbt.NBTPrimitive) " + list + ".get(" + index + ")).getShort()";
            case INT -> list + ".getIntAt(" + index + ")";
            case LONG ->
                    "((net.minecraft.nbt.NBTPrimitive) " + list + ".get(" + index + ")).getLong()";
            case FLOAT -> list + ".getFloatAt(" + index + ")";
            case DOUBLE -> list + ".getDoubleAt(" + index + ")";
            case STRING -> list + ".getStringTagAt(" + index + ")";
            case ITEM_STACK ->
                    "new " + ITEM_STACK + "((" + COMPOUND + ") " + list + ".get(" + index + "))";
            case BLOCK_POS ->
                    NBT_UTIL + ".getPosFromTag((" + COMPOUND + ") " + list + ".get(" + index + "))";
            case NESTED_RECORD ->
                    nestedHelper(type)
                            + ".fromNbt(("
                            + COMPOUND
                            + ") "
                            + list
                            + ".get("
                            + index
                            + "))";
            default -> null;
        };
    }

    /** Map<String, V> write statement; null when V needs multi-line handling. */
    private String mapSet(
            Kind kind, TypeMirror contentType, String mapVar, String keyExpr, String valueExpr) {
        return switch (kind) {
            case BOOLEAN -> mapVar + ".setBoolean(" + keyExpr + ", " + valueExpr + ")";
            case BYTE -> mapVar + ".setByte(" + keyExpr + ", " + valueExpr + ")";
            case SHORT -> mapVar + ".setShort(" + keyExpr + ", " + valueExpr + ")";
            case INT -> mapVar + ".setInteger(" + keyExpr + ", " + valueExpr + ")";
            case LONG -> mapVar + ".setLong(" + keyExpr + ", " + valueExpr + ")";
            case FLOAT -> mapVar + ".setFloat(" + keyExpr + ", " + valueExpr + ")";
            case DOUBLE -> mapVar + ".setDouble(" + keyExpr + ", " + valueExpr + ")";
            case STRING -> mapVar + ".setString(" + keyExpr + ", " + valueExpr + ")";
            case UUID -> mapVar + ".setUniqueId(" + keyExpr + ", " + valueExpr + ")";
            case ITEM_STACK ->
                    mapVar
                            + ".setTag("
                            + keyExpr
                            + ", "
                            + valueExpr
                            + ".writeToNBT(new "
                            + COMPOUND
                            + "()))";
            case BLOCK_POS ->
                    mapVar
                            + ".setTag("
                            + keyExpr
                            + ", "
                            + NBT_UTIL
                            + ".createPosTag("
                            + valueExpr
                            + "))";
            case NESTED_RECORD ->
                    mapVar
                            + ".setTag("
                            + keyExpr
                            + ", "
                            + nestedHelper(contentType)
                            + ".toNbt("
                            + valueExpr
                            + "))";
            case NESTED_CLASS ->
                    mapVar
                            + ".setTag("
                            + keyExpr
                            + ", "
                            + nestedHelper(contentType)
                            + ".write("
                            + valueExpr
                            + ", new "
                            + COMPOUND
                            + "()))";
            case INBT -> mapVar + ".setTag(" + keyExpr + ", " + valueExpr + ".serializeNBT())";
            case NBT_COMPOUND -> mapVar + ".setTag(" + keyExpr + ", " + valueExpr + ")";
            default -> null; // NESTED_CLASS / INBT handled as multi-line
        };
    }

    /** Map<String, V> read expression; null when V needs multi-line handling. */
    private String mapGet(Kind kind, TypeMirror type, String mapVar, String keyExpr) {
        return switch (kind) {
            case BOOLEAN -> mapVar + ".getBoolean(" + keyExpr + ")";
            case BYTE -> mapVar + ".getByte(" + keyExpr + ")";
            case SHORT -> mapVar + ".getShort(" + keyExpr + ")";
            case INT -> mapVar + ".getInteger(" + keyExpr + ")";
            case LONG -> mapVar + ".getLong(" + keyExpr + ")";
            case FLOAT -> mapVar + ".getFloat(" + keyExpr + ")";
            case DOUBLE -> mapVar + ".getDouble(" + keyExpr + ")";
            case STRING -> mapVar + ".getString(" + keyExpr + ")";
            case UUID -> mapVar + ".getUniqueId(" + keyExpr + ")";
            case ITEM_STACK ->
                    "new " + ITEM_STACK + "(" + mapVar + ".getCompoundTag(" + keyExpr + "))";
            case BLOCK_POS ->
                    NBT_UTIL + ".getPosFromTag(" + mapVar + ".getCompoundTag(" + keyExpr + "))";
            case NESTED_RECORD ->
                    nestedHelper(type) + ".fromNbt(" + mapVar + ".getCompoundTag(" + keyExpr + "))";
            case NBT_COMPOUND -> mapVar + ".getCompoundTag(" + keyExpr + ")";
            default -> null;
        };
    }

    private String nestedHelper(TypeMirror typeMirror) {
        Element element = processingEnv.getTypeUtils().asElement(typeMirror);
        if (element instanceof TypeElement typeElement) {
            String pkg =
                    processingEnv
                            .getElementUtils()
                            .getPackageOf(typeElement)
                            .getQualifiedName()
                            .toString();
            String simple = typeElement.getSimpleName() + "Nbt";
            return pkg.isEmpty() ? simple : pkg + "." + simple;
        }
        String type = typeMirror.toString();
        int dot = type.lastIndexOf('.');
        String simple = (dot < 0 ? type : type.substring(dot + 1)) + "Nbt";
        return dot < 0 ? simple : type.substring(0, dot) + "." + simple;
    }

    private void write(String qualifiedName, List<String> lines, Element originating)
            throws IOException {
        Filer filer = processingEnv.getFiler();
        JavaFileObject file = filer.createSourceFile(qualifiedName, originating);
        try (Writer writer = file.openWriter()) {
            for (String line : lines) {
                writer.write(line);
                writer.write('\n');
            }
        }
    }

    private enum Kind {
        BOOLEAN,
        BYTE,
        SHORT,
        INT,
        LONG,
        FLOAT,
        DOUBLE,
        BYTE_ARRAY,
        INT_ARRAY,
        STRING,
        UUID,
        BLOCK_POS,
        ITEM_STACK,
        RESOURCE_LOCATION,
        NBT_COMPOUND,
        ENUM,
        INBT,
        NESTED_RECORD,
        NESTED_CLASS,
        LIST,
        MAP,
        UNSUPPORTED
    }

    /** A field plus the expressions the generated helper uses to access it. */
    private record Field(
            String name,
            String key,
            boolean optional,
            EnumFormat enumFormat,
            TypeMirror type,
            Kind kind,
            TypeMirror contentElement,
            Kind contentKind,
            String get,
            String setPrefix,
            String setSuffix,
            boolean inPlace) {}
}
