package io.github.fubangkun.outlandssugar.processor;

import io.github.fubangkun.outlandssugar.network.AutoPacket;
import io.github.fubangkun.outlandssugar.network.PacketSide;
import java.io.IOException;
import java.io.Writer;
import java.util.*;
import javax.annotation.processing.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;

/** Annotation processor for {@link AutoPacket} records. */
@SupportedAnnotationTypes("io.github.fubangkun.outlandssugar.network.AutoPacket")
@SupportedOptions("outlands.packetPackage")
public final class AutoPacketProcessor extends AbstractProcessor {
    private static final String OPTION_PACKET_PACKAGE = "outlands.packetPackage";
    private static final String MESSAGE_CONTEXT =
            "net.minecraftforge.fml.common.network.simpleimpl.MessageContext";
    private final List<PacketSpec> collectedPackets = new ArrayList<>();
    private boolean generatedRegistry;

    private static boolean isType(TypeMirror mirror, String qualifiedName) {
        if (mirror.getKind() != TypeKind.DECLARED) {
            return false;
        }
        Element element = ((DeclaredType) mirror).asElement();
        return element instanceof TypeElement typeElement
                && typeElement.getQualifiedName().contentEquals(qualifiedName);
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        Messager messager = processingEnv.getMessager();
        Elements elements = processingEnv.getElementUtils();

        for (Element element : roundEnv.getElementsAnnotatedWith(AutoPacket.class)) {
            if (element.getKind() != ElementKind.RECORD) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "@AutoPacket can only be applied to a Java record.",
                        element);
                continue;
            }
            TypeElement recordType = (TypeElement) element;
            PacketSpec spec = inspectRecord(recordType, elements, messager);
            if (spec == null) {
                continue;
            }
            collectedPackets.add(spec);
            try {
                generateMessageClass(spec);
            } catch (IOException exception) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Failed to generate packet wrapper: " + exception.getMessage(),
                        recordType);
            }
        }

        if (!roundEnv.processingOver() && !generatedRegistry && !collectedPackets.isEmpty()) {
            generatedRegistry = true;
            try {
                generateRegistryClass();
            } catch (IOException exception) {
                messager.printMessage(
                        Diagnostic.Kind.ERROR,
                        "Failed to generate AutoPackets registry: " + exception.getMessage());
            }
        }
        return true;
    }

    private PacketSpec inspectRecord(TypeElement recordType, Elements elements, Messager messager) {
        if (!recordType.getModifiers().contains(Modifier.PUBLIC)) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR, "@AutoPacket record must be public.", recordType);
            return null;
        }
        if (recordType.getNestingKind().isNested()) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@AutoPacket record must be a top-level type.",
                    recordType);
            return null;
        }

        HandleKind handleKind = findHandleMethod(recordType);
        if (handleKind == null) {
            messager.printMessage(
                    Diagnostic.Kind.ERROR,
                    "@AutoPacket record must declare either `public void handle(MessageContext ctx)` "
                            + "or `public static void handle("
                            + recordType.getSimpleName()
                            + " pkt, MessageContext ctx)`.",
                    recordType);
            return null;
        }

        AutoPacket annotation = recordType.getAnnotation(AutoPacket.class);
        PackageElement pkg = elements.getPackageOf(recordType);
        String packageName = pkg.isUnnamed() ? "" : pkg.getQualifiedName().toString();
        String simpleName = recordType.getSimpleName().toString();
        String qualifiedName = recordType.getQualifiedName().toString();
        String messageSimpleName = simpleName + "Message";
        String messageQualifiedName =
                packageName.isEmpty() ? messageSimpleName : packageName + "." + messageSimpleName;

        return new PacketSpec(
                recordType,
                packageName,
                simpleName,
                qualifiedName,
                messageSimpleName,
                messageQualifiedName,
                annotation.side(),
                annotation.id(),
                annotation.mainThread(),
                handleKind);
    }

    private HandleKind findHandleMethod(TypeElement recordType) {
        Types types = processingEnv.getTypeUtils();
        for (Element enclosed : recordType.getEnclosedElements()) {
            if (enclosed.getKind() != ElementKind.METHOD) {
                continue;
            }
            ExecutableElement method = (ExecutableElement) enclosed;
            if (!method.getSimpleName().contentEquals("handle")
                    || !method.getModifiers().contains(Modifier.PUBLIC)
                    || method.getReturnType().getKind() != TypeKind.VOID) {
                continue;
            }
            List<? extends VariableElement> params = method.getParameters();
            if (!method.getModifiers().contains(Modifier.STATIC) && params.size() == 1) {
                if (isType(params.getFirst().asType(), MESSAGE_CONTEXT)) {
                    return HandleKind.INSTANCE;
                }
            } else if (method.getModifiers().contains(Modifier.STATIC) && params.size() == 2) {
                if (types.isSameType(params.get(0).asType(), recordType.asType())
                        && isType(params.get(1).asType(), MESSAGE_CONTEXT)) {
                    return HandleKind.STATIC;
                }
            }
        }
        return null;
    }

    private void generateMessageClass(PacketSpec spec) throws IOException {
        List<? extends RecordComponentElement> components = spec.element().getRecordComponents();
        StringBuilder code = new StringBuilder();
        if (!spec.packageName().isEmpty()) {
            code.append("package ").append(spec.packageName()).append(";\n\n");
        }
        code.append(
                """
                import io.netty.buffer.ByteBuf;
                import net.minecraftforge.fml.common.FMLCommonHandler;
                import net.minecraftforge.fml.common.network.ByteBufUtils;
                import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
                import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
                import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

                import javax.annotation.processing.Generated;

                @Generated("io.github.fubangkun.outlandssugar.processor.AutoPacketProcessor")
                """);
        code.append("public final class ")
                .append(spec.messageSimpleName())
                .append(" implements IMessage, IMessageHandler<")
                .append(spec.messageSimpleName())
                .append(", IMessage> {\n");
        code.append("    private ").append(spec.simpleName()).append(" packet;\n\n");
        code.append("    public ").append(spec.messageSimpleName()).append("() {\n    }\n\n");
        code.append("    public ")
                .append(spec.messageSimpleName())
                .append("(")
                .append(spec.simpleName())
                .append(" packet) {\n");
        code.append("        this.packet = packet;\n    }\n\n");
        code.append("    public ").append(spec.simpleName()).append(" getPacket() {\n");
        code.append("        return packet;\n    }\n\n");
        code.append("    private static final org.apache.logging.log4j.Logger LOGGER =\n");
        code.append("            org.apache.logging.log4j.LogManager.getLogger(")
                .append(spec.messageSimpleName())
                .append(".class);\n\n");
        code.append(
                """
                    private static final int MAX_COLLECTION_ELEMENTS = 4096;
                    private static final int MAX_BYTE_ARRAY_BYTES = 8 * 1024 * 1024;
                    private static final int MAX_STRING_BYTES = 65535;

                    private static String readBoundedString(ByteBuf buf) {
                        int length = ByteBufUtils.readVarInt(buf, 5);
                        if (length < 0 || length > MAX_STRING_BYTES || length > buf.readableBytes()) {
                            throw new io.netty.handler.codec.CorruptedFrameException(
                                    "String length out of bounds: " + length);
                        }
                        String value = buf.toString(buf.readerIndex(), length, java.nio.charset.StandardCharsets.UTF_8);
                        buf.readerIndex(buf.readerIndex() + length);
                        return value;
                    }

                    private static void checkCollectionLength(int length, int max, String kind) {
                        if (length < 0 || length > max) {
                            throw new io.netty.handler.codec.CorruptedFrameException(
                                    kind + " length out of bounds: " + length);
                        }
                    }

                """);

        // fromBytes
        code.append("    @Override\n    public void fromBytes(ByteBuf buf) {\n");
        List<String> argNames = new ArrayList<>(components.size());
        int varCounter = 0;
        for (RecordComponentElement component : components) {
            String varName = "c_" + component.getSimpleName();
            argNames.add(varName);
            String typeName = component.asType().toString();
            code.append("        ").append(typeName).append(" ").append(varName).append(";\n");
            varCounter =
                    appendRead(
                            code, "        ", varName, component.asType(), component, varCounter);
        }
        code.append("        this.packet = new ")
                .append(spec.simpleName())
                .append("(")
                .append(String.join(", ", argNames))
                .append(");\n");
        code.append("    }\n\n");

        // toBytes
        code.append("    @Override\n    public void toBytes(ByteBuf buf) {\n");
        for (RecordComponentElement component : components) {
            String accessor = "this.packet." + component.getSimpleName() + "()";
            varCounter =
                    appendWrite(
                            code, "        ", accessor, component.asType(), component, varCounter);
        }
        code.append("    }\n\n");

        code.append(
                "    private static void reportHandlerFailure(MessageContext ctx, Throwable failure) {\n");
        code.append(
                "        LOGGER.error(\"Failed to handle @AutoPacket; disconnecting sender\", failure);\n");
        code.append("        try {\n");
        code.append("            if (ctx != null && ctx.netHandler != null) {\n");
        code.append("                ctx.netHandler.onDisconnect(\n");
        code.append(
                "                        new net.minecraft.util.text.TextComponentString(\"Invalid packet\"));\n");
        code.append("            }\n");
        code.append("        } catch (RuntimeException disconnectFailure) {\n");
        code.append(
                "            LOGGER.error(\"Failed to disconnect sender after packet handler failure\", disconnectFailure);\n");
        code.append("        }\n");
        code.append("    }\n\n");

        // The message itself is the handler, so each packet costs one class instead of two.
        code.append("    @Override\n");
        code.append("    public IMessage onMessage(")
                .append(spec.messageSimpleName())
                .append(" message, MessageContext ctx) {\n");
        String invoke =
                spec.handleKind() == HandleKind.INSTANCE
                        ? "message.getPacket().handle(ctx)"
                        : spec.simpleName() + ".handle(message.getPacket(), ctx)";
        if (spec.mainThread()) {
            code.append(
                    "        FMLCommonHandler.instance().getWorldThread(ctx.netHandler).addScheduledTask(() -> {\n");
            code.append("            try {\n");
            code.append("                ").append(invoke).append(";\n");
            code.append("            } catch (Throwable failure) {\n");
            code.append("                reportHandlerFailure(ctx, failure);\n");
            code.append("            }\n");
            code.append("        });\n");
        } else {
            code.append("        try {\n");
            code.append("            ").append(invoke).append(";\n");
            code.append("        } catch (Throwable failure) {\n");
            code.append("            reportHandlerFailure(ctx, failure);\n");
            code.append("        }\n");
        }
        code.append("        return null;\n");
        code.append("    }\n");
        code.append("}\n");

        Filer filer = processingEnv.getFiler();
        JavaFileObject file = filer.createSourceFile(spec.messageQualifiedName(), spec.element());
        try (Writer writer = file.openWriter()) {
            writer.write(code.toString());
        }
    }

    private void generateRegistryClass() throws IOException {
        List<PacketSpec> sorted = new ArrayList<>(collectedPackets);
        sorted.sort(Comparator.comparing(PacketSpec::qualifiedName));

        String targetPackage =
                processingEnv.getOptions().getOrDefault(OPTION_PACKET_PACKAGE, "").trim();
        if (targetPackage.isEmpty()) {
            targetPackage = sorted.getFirst().packageName();
        }
        String qualifiedName =
                targetPackage.isEmpty() ? "AutoPackets" : targetPackage + ".AutoPackets";

        // Assign deterministic discriminator IDs.
        Set<Integer> usedIds = new HashSet<>();
        int[] assignedIds = new int[sorted.size()];
        for (int i = 0; i < sorted.size(); i++) {
            int explicit = sorted.get(i).explicitId();
            if (explicit >= 0) {
                if (!usedIds.add(explicit)) {
                    processingEnv
                            .getMessager()
                            .printMessage(
                                    Diagnostic.Kind.ERROR,
                                    "Duplicate @AutoPacket id " + explicit,
                                    sorted.get(i).element());
                }
                assignedIds[i] = explicit;
            } else {
                assignedIds[i] = -1;
            }
        }
        int nextId = 0;
        for (int i = 0; i < sorted.size(); i++) {
            if (assignedIds[i] < 0) {
                while (usedIds.contains(nextId)) {
                    nextId++;
                }
                assignedIds[i] = nextId;
                usedIds.add(nextId);
            }
        }

        StringBuilder code = new StringBuilder();
        if (!targetPackage.isEmpty()) {
            code.append("package ").append(targetPackage).append(";\n\n");
        }
        code.append(
                """
                import net.minecraft.entity.player.EntityPlayerMP;
                import net.minecraftforge.fml.common.network.NetworkRegistry;
                import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
                import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
                import net.minecraftforge.fml.relauncher.Side;

                import javax.annotation.processing.Generated;

                @Generated("io.github.fubangkun.outlandssugar.processor.AutoPacketProcessor")
                public final class AutoPackets {
                    private AutoPackets() {
                    }

                    public static void registerAll(SimpleNetworkWrapper network) {
                """);
        for (int i = 0; i < sorted.size(); i++) {
            PacketSpec spec = sorted.get(i);
            int id = assignedIds[i];
            if (spec.side() == PacketSide.CLIENT || spec.side() == PacketSide.BOTH) {
                code.append("        network.registerMessage(")
                        .append(spec.messageQualifiedName())
                        .append(".class, ")
                        .append(spec.messageQualifiedName())
                        .append(".class, ")
                        .append(id)
                        .append(", Side.CLIENT);\n");
            }
            if (spec.side() == PacketSide.SERVER || spec.side() == PacketSide.BOTH) {
                code.append("        network.registerMessage(")
                        .append(spec.messageQualifiedName())
                        .append(".class, ")
                        .append(spec.messageQualifiedName())
                        .append(".class, ")
                        .append(id)
                        .append(", Side.SERVER);\n");
            }
        }
        code.append("    }\n\n");
        code.append("    public static IMessage toMessage(Object packet) {\n");
        code.append("        return switch (packet) {\n");
        for (PacketSpec spec : sorted) {
            code.append("            case ")
                    .append(spec.qualifiedName())
                    .append(" p -> new ")
                    .append(spec.messageQualifiedName())
                    .append("(p);\n");
        }
        code.append(
                """
                            default -> throw new IllegalArgumentException(
                                    "Not a registered @AutoPacket record: " + packet.getClass().getName());
                        };
                    }

                    public static void sendToServer(SimpleNetworkWrapper network, Object packet) {
                        network.sendToServer(toMessage(packet));
                    }

                    public static void sendTo(SimpleNetworkWrapper network, Object packet, EntityPlayerMP player) {
                        network.sendTo(toMessage(packet), player);
                    }

                    public static void sendToAll(SimpleNetworkWrapper network, Object packet) {
                        network.sendToAll(toMessage(packet));
                    }

                    public static void sendToAllAround(
                            SimpleNetworkWrapper network, Object packet, NetworkRegistry.TargetPoint point) {
                        network.sendToAllAround(toMessage(packet), point);
                    }

                    public static void sendToDimension(SimpleNetworkWrapper network, Object packet, int dimensionId) {
                        network.sendToDimension(toMessage(packet), dimensionId);
                    }
                }
                """);

        Element[] originating = sorted.stream().map(PacketSpec::element).toArray(Element[]::new);
        JavaFileObject file = processingEnv.getFiler().createSourceFile(qualifiedName, originating);
        try (Writer writer = file.openWriter()) {
            writer.write(code.toString());
        }
    }

    private int appendRead(
            StringBuilder code,
            String indent,
            String targetVar,
            TypeMirror type,
            Element errorElement,
            int varCounter) {
        switch (type.getKind()) {
            case BOOLEAN -> {
                code.append(indent).append(targetVar).append(" = buf.readBoolean();\n");
                return varCounter;
            }
            case BYTE -> {
                code.append(indent).append(targetVar).append(" = buf.readByte();\n");
                return varCounter;
            }
            case SHORT -> {
                code.append(indent).append(targetVar).append(" = buf.readShort();\n");
                return varCounter;
            }
            case INT -> {
                code.append(indent)
                        .append(targetVar)
                        .append(" = ByteBufUtils.readVarInt(buf, 5);\n");
                return varCounter;
            }
            case LONG -> {
                code.append(indent).append(targetVar).append(" = buf.readLong();\n");
                return varCounter;
            }
            case FLOAT -> {
                code.append(indent).append(targetVar).append(" = buf.readFloat();\n");
                return varCounter;
            }
            case DOUBLE -> {
                code.append(indent).append(targetVar).append(" = buf.readDouble();\n");
                return varCounter;
            }
            case CHAR -> {
                code.append(indent).append(targetVar).append(" = buf.readChar();\n");
                return varCounter;
            }
            case ARRAY -> {
                ArrayType arrayType = (ArrayType) type;
                TypeMirror elem = arrayType.getComponentType();
                String lenVar = "len_" + (++varCounter);
                String idxVar = "i_" + varCounter;
                String elemVar = "el_" + varCounter;
                code.append(indent)
                        .append("int ")
                        .append(lenVar)
                        .append(" = ByteBufUtils.readVarInt(buf, 5);\n");
                if (elem.getKind() == TypeKind.BYTE) {
                    code.append(indent)
                            .append("checkCollectionLength(")
                            .append(lenVar)
                            .append(", MAX_BYTE_ARRAY_BYTES, \"byte[]\");\n");
                    code.append(indent)
                            .append("if (")
                            .append(lenVar)
                            .append(
                                    " > buf.readableBytes()) { throw new io.netty.handler.codec.CorruptedFrameException(\"byte[] length exceeds readable bytes: \" + ")
                            .append(lenVar)
                            .append("); }\n");
                } else {
                    code.append(indent)
                            .append("checkCollectionLength(")
                            .append(lenVar)
                            .append(", MAX_COLLECTION_ELEMENTS, \"array\");\n");
                }
                code.append(indent)
                        .append(targetVar)
                        .append(" = new ")
                        .append(elem)
                        .append("[")
                        .append(lenVar)
                        .append("];\n");
                code.append(indent)
                        .append("for (int ")
                        .append(idxVar)
                        .append(" = 0; ")
                        .append(idxVar)
                        .append(" < ")
                        .append(lenVar)
                        .append("; ")
                        .append(idxVar)
                        .append("++) {\n");
                code.append(indent)
                        .append("    ")
                        .append(elem)
                        .append(" ")
                        .append(elemVar)
                        .append(";\n");
                varCounter =
                        appendRead(code, indent + "    ", elemVar, elem, errorElement, varCounter);
                code.append(indent)
                        .append("    ")
                        .append(targetVar)
                        .append("[")
                        .append(idxVar)
                        .append("] = ")
                        .append(elemVar)
                        .append(";\n");
                code.append(indent).append("}\n");
                return varCounter;
            }
            case DECLARED -> {
                DeclaredType declared = (DeclaredType) type;
                TypeElement typeElement = (TypeElement) declared.asElement();
                String qName = typeElement.getQualifiedName().toString();
                switch (qName) {
                    case "java.lang.Boolean" ->
                            code.append(indent).append(targetVar).append(" = buf.readBoolean();\n");
                    case "java.lang.Byte" ->
                            code.append(indent).append(targetVar).append(" = buf.readByte();\n");
                    case "java.lang.Short" ->
                            code.append(indent).append(targetVar).append(" = buf.readShort();\n");
                    case "java.lang.Integer" ->
                            code.append(indent)
                                    .append(targetVar)
                                    .append(" = ByteBufUtils.readVarInt(buf, 5);\n");
                    case "java.lang.Long" ->
                            code.append(indent).append(targetVar).append(" = buf.readLong();\n");
                    case "java.lang.Float" ->
                            code.append(indent).append(targetVar).append(" = buf.readFloat();\n");
                    case "java.lang.Double" ->
                            code.append(indent).append(targetVar).append(" = buf.readDouble();\n");
                    case "java.lang.Character" ->
                            code.append(indent).append(targetVar).append(" = buf.readChar();\n");
                    case "java.lang.String" ->
                            code.append(indent)
                                    .append(targetVar)
                                    .append(" = readBoundedString(buf);\n");
                    case "java.util.UUID" ->
                            code.append(indent)
                                    .append(targetVar)
                                    .append(
                                            " = new java.util.UUID(buf.readLong(), buf.readLong());\n");
                    case "net.minecraft.util.math.BlockPos" ->
                            code.append(indent)
                                    .append(targetVar)
                                    .append(
                                            " = net.minecraft.util.math.BlockPos.fromLong(buf.readLong());\n");
                    case "net.minecraft.util.math.Vec3d" ->
                            code.append(indent)
                                    .append(targetVar)
                                    .append(
                                            " = new net.minecraft.util.math.Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble());\n");
                    case "net.minecraft.nbt.NBTTagCompound" ->
                            code.append(indent)
                                    .append(targetVar)
                                    .append(" = ByteBufUtils.readTag(buf);\n");
                    case "net.minecraft.item.ItemStack" ->
                            code.append(indent)
                                    .append(targetVar)
                                    .append(" = ByteBufUtils.readItemStack(buf);\n");
                    case "net.minecraft.util.ResourceLocation" ->
                            code.append(indent)
                                    .append(targetVar)
                                    .append(
                                            " = new net.minecraft.util.ResourceLocation(readBoundedString(buf));\n");
                    case "java.util.List" -> {
                        if (declared.getTypeArguments().size() != 1) {
                            unsupported(type, errorElement);
                            return varCounter;
                        }
                        TypeMirror elem = declared.getTypeArguments().getFirst();
                        String lenVar = "len_" + (++varCounter);
                        String idxVar = "i_" + varCounter;
                        String elemVar = "el_" + varCounter;
                        code.append(indent)
                                .append("int ")
                                .append(lenVar)
                                .append(" = ByteBufUtils.readVarInt(buf, 5);\n");
                        code.append(indent)
                                .append("checkCollectionLength(")
                                .append(lenVar)
                                .append(", MAX_COLLECTION_ELEMENTS, \"list\");\n");
                        code.append(indent)
                                .append(targetVar)
                                .append(" = new java.util.ArrayList<>(")
                                .append(lenVar)
                                .append(");\n");
                        code.append(indent)
                                .append("for (int ")
                                .append(idxVar)
                                .append(" = 0; ")
                                .append(idxVar)
                                .append(" < ")
                                .append(lenVar)
                                .append("; ")
                                .append(idxVar)
                                .append("++) {\n");
                        code.append(indent)
                                .append("    ")
                                .append(elem.toString())
                                .append(" ")
                                .append(elemVar)
                                .append(";\n");
                        varCounter =
                                appendRead(
                                        code,
                                        indent + "    ",
                                        elemVar,
                                        elem,
                                        errorElement,
                                        varCounter);
                        code.append(indent)
                                .append("    ")
                                .append(targetVar)
                                .append(".add(")
                                .append(elemVar)
                                .append(");\n");
                        code.append(indent).append("}\n");
                    }
                    default -> {
                        if (typeElement.getKind() == ElementKind.ENUM) {
                            String ordVar = "ord_" + (++varCounter);
                            code.append(indent)
                                    .append("int ")
                                    .append(ordVar)
                                    .append(" = ByteBufUtils.readVarInt(buf, 5);\n");
                            code.append(indent)
                                    .append("if (")
                                    .append(ordVar)
                                    .append(" < 0 || ")
                                    .append(ordVar)
                                    .append(" >= ")
                                    .append(qName)
                                    .append(".values().length) {\n");
                            code.append(indent)
                                    .append(
                                            "    throw new io.netty.handler.codec.CorruptedFrameException(\"Enum ordinal out of bounds: \" + ")
                                    .append(ordVar)
                                    .append(");\n");
                            code.append(indent).append("}\n");
                            code.append(indent)
                                    .append(targetVar)
                                    .append(" = ")
                                    .append(qName)
                                    .append(".values()[")
                                    .append(ordVar)
                                    .append("];\n");
                        } else if (typeElement.getKind() == ElementKind.RECORD) {
                            List<String> nestedArgs = new ArrayList<>();
                            for (RecordComponentElement nested :
                                    typeElement.getRecordComponents()) {
                                String nVar = "nc_" + (++varCounter);
                                nestedArgs.add(nVar);
                                code.append(indent)
                                        .append(nested.asType().toString())
                                        .append(" ")
                                        .append(nVar)
                                        .append(";\n");
                                varCounter =
                                        appendRead(
                                                code,
                                                indent,
                                                nVar,
                                                nested.asType(),
                                                errorElement,
                                                varCounter);
                            }
                            code.append(indent)
                                    .append(targetVar)
                                    .append(" = new ")
                                    .append(qName)
                                    .append("(")
                                    .append(String.join(", ", nestedArgs))
                                    .append(");\n");
                        } else {
                            unsupported(type, errorElement);
                        }
                    }
                }
                return varCounter;
            }
            default -> {
                unsupported(type, errorElement);
                return varCounter;
            }
        }
    }

    private int appendWrite(
            StringBuilder code,
            String indent,
            String expr,
            TypeMirror type,
            Element errorElement,
            int varCounter) {
        switch (type.getKind()) {
            case BOOLEAN ->
                    code.append(indent).append("buf.writeBoolean(").append(expr).append(");\n");
            case BYTE -> code.append(indent).append("buf.writeByte(").append(expr).append(");\n");
            case SHORT -> code.append(indent).append("buf.writeShort(").append(expr).append(");\n");
            case INT ->
                    code.append(indent)
                            .append("ByteBufUtils.writeVarInt(buf, ")
                            .append(expr)
                            .append(", 5);\n");
            case LONG -> code.append(indent).append("buf.writeLong(").append(expr).append(");\n");
            case FLOAT -> code.append(indent).append("buf.writeFloat(").append(expr).append(");\n");
            case DOUBLE ->
                    code.append(indent).append("buf.writeDouble(").append(expr).append(");\n");
            case CHAR -> code.append(indent).append("buf.writeChar(").append(expr).append(");\n");
            case ARRAY -> {
                ArrayType arrayType = (ArrayType) type;
                TypeMirror elem = arrayType.getComponentType();
                String itemVar = "item_" + (++varCounter);
                code.append(indent)
                        .append("ByteBufUtils.writeVarInt(buf, ")
                        .append(expr)
                        .append(".length, 5);\n");
                code.append(indent)
                        .append("for (")
                        .append(elem.toString())
                        .append(" ")
                        .append(itemVar)
                        .append(" : ")
                        .append(expr)
                        .append(") {\n");
                varCounter =
                        appendWrite(code, indent + "    ", itemVar, elem, errorElement, varCounter);
                code.append(indent).append("}\n");
            }
            case DECLARED -> {
                DeclaredType declared = (DeclaredType) type;
                TypeElement typeElement = (TypeElement) declared.asElement();
                String qName = typeElement.getQualifiedName().toString();
                switch (qName) {
                    case "java.lang.Boolean" ->
                            code.append(indent)
                                    .append("buf.writeBoolean(")
                                    .append(expr)
                                    .append(");\n");
                    case "java.lang.Byte" ->
                            code.append(indent)
                                    .append("buf.writeByte(")
                                    .append(expr)
                                    .append(");\n");
                    case "java.lang.Short" ->
                            code.append(indent)
                                    .append("buf.writeShort(")
                                    .append(expr)
                                    .append(");\n");
                    case "java.lang.Integer" ->
                            code.append(indent)
                                    .append("ByteBufUtils.writeVarInt(buf, ")
                                    .append(expr)
                                    .append(", 5);\n");
                    case "java.lang.Long" ->
                            code.append(indent)
                                    .append("buf.writeLong(")
                                    .append(expr)
                                    .append(");\n");
                    case "java.lang.Float" ->
                            code.append(indent)
                                    .append("buf.writeFloat(")
                                    .append(expr)
                                    .append(");\n");
                    case "java.lang.Double" ->
                            code.append(indent)
                                    .append("buf.writeDouble(")
                                    .append(expr)
                                    .append(");\n");
                    case "java.lang.Character" ->
                            code.append(indent)
                                    .append("buf.writeChar(")
                                    .append(expr)
                                    .append(");\n");
                    case "java.lang.String" ->
                            code.append(indent)
                                    .append("ByteBufUtils.writeUTF8String(buf, ")
                                    .append(expr)
                                    .append(");\n");
                    case "java.util.UUID" -> {
                        code.append(indent)
                                .append("buf.writeLong(")
                                .append(expr)
                                .append(".getMostSignificantBits());\n");
                        code.append(indent)
                                .append("buf.writeLong(")
                                .append(expr)
                                .append(".getLeastSignificantBits());\n");
                    }
                    case "net.minecraft.util.math.BlockPos" ->
                            code.append(indent)
                                    .append("buf.writeLong(")
                                    .append(expr)
                                    .append(".toLong());\n");
                    case "net.minecraft.util.math.Vec3d" -> {
                        code.append(indent)
                                .append("buf.writeDouble(")
                                .append(expr)
                                .append(".x);\n");
                        code.append(indent)
                                .append("buf.writeDouble(")
                                .append(expr)
                                .append(".y);\n");
                        code.append(indent)
                                .append("buf.writeDouble(")
                                .append(expr)
                                .append(".z);\n");
                    }
                    case "net.minecraft.nbt.NBTTagCompound" ->
                            code.append(indent)
                                    .append("ByteBufUtils.writeTag(buf, ")
                                    .append(expr)
                                    .append(");\n");
                    case "net.minecraft.item.ItemStack" ->
                            code.append(indent)
                                    .append("ByteBufUtils.writeItemStack(buf, ")
                                    .append(expr)
                                    .append(");\n");
                    case "net.minecraft.util.ResourceLocation" ->
                            code.append(indent)
                                    .append("ByteBufUtils.writeUTF8String(buf, ")
                                    .append(expr)
                                    .append(".toString());\n");
                    case "java.util.List" -> {
                        if (declared.getTypeArguments().size() != 1) {
                            unsupported(type, errorElement);
                            return varCounter;
                        }
                        TypeMirror elem = declared.getTypeArguments().getFirst();
                        String itemVar = "item_" + (++varCounter);
                        code.append(indent)
                                .append("ByteBufUtils.writeVarInt(buf, ")
                                .append(expr)
                                .append(".size(), 5);\n");
                        code.append(indent)
                                .append("for (")
                                .append(elem.toString())
                                .append(" ")
                                .append(itemVar)
                                .append(" : ")
                                .append(expr)
                                .append(") {\n");
                        varCounter =
                                appendWrite(
                                        code,
                                        indent + "    ",
                                        itemVar,
                                        elem,
                                        errorElement,
                                        varCounter);
                        code.append(indent).append("}\n");
                    }
                    default -> {
                        if (typeElement.getKind() == ElementKind.ENUM) {
                            code.append(indent)
                                    .append("ByteBufUtils.writeVarInt(buf, ")
                                    .append(expr)
                                    .append(".ordinal(), 5);\n");
                        } else if (typeElement.getKind() == ElementKind.RECORD) {
                            for (RecordComponentElement nested :
                                    typeElement.getRecordComponents()) {
                                varCounter =
                                        appendWrite(
                                                code,
                                                indent,
                                                expr + "." + nested.getSimpleName() + "()",
                                                nested.asType(),
                                                errorElement,
                                                varCounter);
                            }
                        } else {
                            unsupported(type, errorElement);
                        }
                    }
                }
            }
            default -> unsupported(type, errorElement);
        }
        return varCounter;
    }

    private void unsupported(TypeMirror type, Element errorElement) {
        processingEnv
                .getMessager()
                .printMessage(
                        Diagnostic.Kind.ERROR,
                        "Unsupported @AutoPacket record component type: " + type,
                        errorElement);
    }

    private enum HandleKind {
        INSTANCE,
        STATIC
    }

    private record PacketSpec(
            TypeElement element,
            String packageName,
            String simpleName,
            String qualifiedName,
            String messageSimpleName,
            String messageQualifiedName,
            PacketSide side,
            int explicitId,
            boolean mainThread,
            HandleKind handleKind) {}
}
