package io.github.fubangkun.outlandsgradle.internal;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.annotation.Nonnull;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

/**
 * Scans compiled project classes for cross-side references in method bodies.
 *
 * <p>A method starts in the {@link Side#COMMON} context. A class-level annotation, a method-level
 * annotation, a client/server package convention, or a client/server superclass narrows the
 * context. Lambda bodies are compiled into synthetic {@code lambda$...} methods; each such method
 * inherits the context of the outer method that captured it, so a lambda inside a common method is
 * still checked.
 */
public final class SideCallScanner {
    private final SideSymbolIndex index;
    private final List<Violation> violations = new ArrayList<>();

    public SideCallScanner(SideSymbolIndex index) {
        this.index = index;
    }

    private static Side declaredSide(MethodNode method) {
        return SideSymbolIndex.annotationSide(
                method.visibleAnnotations, method.invisibleAnnotations);
    }

    private static String methodKey(String owner, MethodNode method) {
        return SideSymbolIndex.methodKey(owner, method.name, method.desc);
    }

    private static String methodKey(String owner, String name, String descriptor) {
        return SideSymbolIndex.methodKey(owner, name, descriptor);
    }

    public List<Violation> scan(Path classesDirectory) throws Exception {
        if (!Files.isDirectory(classesDirectory)) {
            return violations;
        }
        List<ClassNode> classes = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(classesDirectory)) {
            for (Path path :
                    (Iterable<Path>)
                            stream.filter(Files::isRegularFile)
                                            .filter(path -> path.toString().endsWith(".class"))
                                    ::iterator) {
                ClassNode node = new ClassNode();
                try {
                    new ClassReader(Files.readAllBytes(path)).accept(node, 0);
                    classes.add(node);
                } catch (RuntimeException ignored) {
                    // Not a readable class file; nothing to check.
                }
            }
        }

        Map<String, String> owners = new HashMap<>();
        for (ClassNode node : classes) {
            String name = node.name;
            owners.put(name, name);
            for (MethodNode method : node.methods) {
                owners.put(methodKey(name, method), name);
            }
        }

        // Pass 1: resolve each method's context and remember which lambda each invokedynamic
        // captures, so synthetic lambda methods inherit the enclosing method's context.
        Map<String, Side> contexts = new HashMap<>();
        Map<String, String> lambdaParents = new HashMap<>();
        Map<String, ClassNode> methodClasses = new HashMap<>();
        Map<String, MethodNode> methodNodes = new HashMap<>();
        for (ClassNode node : classes) {
            Side classSide = contextOfClass(node);
            for (MethodNode method : node.methods) {
                String key = methodKey(node.name, method);
                methodClasses.put(key, node);
                methodNodes.put(key, method);
                Side side = SideSymbolIndex.declaredPackageSide(node.name);
                if (side == Side.COMMON) {
                    side = classSide;
                }
                Side declared = declaredSide(method);
                if (declared != null) {
                    side = declared;
                }
                contexts.put(key, side);
                for (AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof InvokeDynamicInsnNode dynamic) {
                        for (Object argument : dynamic.bsmArgs) {
                            if (argument instanceof Handle handle
                                    && handle.getOwner().equals(node.name)
                                    && handle.getName().startsWith("lambda$")) {
                                lambdaParents.put(
                                        methodKey(node.name, handle.getName(), handle.getDesc()),
                                        key);
                            }
                        }
                    }
                }
            }
        }
        boolean changed;
        do {
            changed = false;
            for (Map.Entry<String, String> entry : lambdaParents.entrySet()) {
                Side parent = contexts.get(entry.getValue());
                if (parent == null) {
                    continue;
                }
                Side current = contexts.getOrDefault(entry.getKey(), Side.COMMON);
                if (current == Side.COMMON && parent != Side.COMMON) {
                    contexts.put(entry.getKey(), parent);
                    changed = true;
                }
            }
        } while (changed);

        // Pass 2: report references that cross a side boundary.
        for (ClassNode node : classes) {
            if (index.isSuppressedClass(node.name)) {
                continue;
            }
            for (MethodNode method : node.methods) {
                String key = methodKey(node.name, method);
                if (index.isSuppressedMethod(node.name, method.name, method.desc)) {
                    continue;
                }
                Side context = contexts.getOrDefault(key, Side.COMMON);
                checkBody(node, method, context);
            }
        }
        return violations;
    }

    private Side contextOfClass(ClassNode node) {
        Side side = index.sideOfClass(node.name);
        if (side == Side.COMMON) {
            side = SideSymbolIndex.declaredPackageSide(node.name);
        }
        String superName = node.superName;
        if (superName != null) {
            Side fromSuper = index.sideOfClass(superName);
            if (fromSuper != Side.COMMON) {
                side = fromSuper;
            }
        }
        for (String itf : node.interfaces) {
            Side fromInterface = index.sideOfClass(itf);
            if (fromInterface != Side.COMMON) {
                side = fromInterface;
            }
        }
        return side;
    }

    private void checkBody(ClassNode node, MethodNode method, Side context) {
        int line = 0;
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof LineNumberNode lineNumber) {
                line = lineNumber.line;
                continue;
            }
            if (instruction instanceof MethodInsnNode call) {
                checkMethod(
                        node,
                        method.name,
                        line,
                        context,
                        call.owner,
                        call.name,
                        call.desc,
                        "calls " + call.owner.replace('/', '.') + "." + call.name + "()");
            } else if (instruction instanceof FieldInsnNode field) {
                Side side = index.sideOfField(field.owner, field.name);
                report(
                        node,
                        method.name,
                        line,
                        context,
                        side,
                        "accesses field " + field.owner.replace('/', '.') + "." + field.name);
            } else if (instruction instanceof TypeInsnNode typeInsn) {
                Side side = sideOfType(typeInsn.desc);
                report(
                        node,
                        method.name,
                        line,
                        context,
                        side,
                        "references type " + typeInsn.desc.replace('/', '.'));
            } else if (instruction instanceof LdcInsnNode ldc && ldc.cst instanceof Type type) {
                Side side = sideOfType(type.getInternalName());
                report(
                        node,
                        method.name,
                        line,
                        context,
                        side,
                        "references class literal " + type.getInternalName().replace('/', '.'));
            } else if (instruction instanceof InvokeDynamicInsnNode dynamic) {
                for (Object argument : dynamic.bsmArgs) {
                    if (argument instanceof Handle handle) {
                        Side side =
                                handle.getTag() == org.objectweb.asm.Opcodes.H_GETFIELD
                                                || handle.getTag()
                                                        == org.objectweb.asm.Opcodes.H_PUTFIELD
                                                || handle.getTag()
                                                        == org.objectweb.asm.Opcodes.H_GETSTATIC
                                                || handle.getTag()
                                                        == org.objectweb.asm.Opcodes.H_PUTSTATIC
                                        ? index.sideOfField(handle.getOwner(), handle.getName())
                                        : index.sideOfMethod(
                                                handle.getOwner(),
                                                handle.getName(),
                                                handle.getDesc());
                        report(
                                node,
                                method.name,
                                line,
                                context,
                                side,
                                "captures "
                                        + handle.getOwner().replace('/', '.')
                                        + "."
                                        + handle.getName()
                                        + " via lambda");
                    } else if (argument instanceof Type type) {
                        report(
                                node,
                                method.name,
                                line,
                                context,
                                sideOfType(type.getInternalName()),
                                "captures class literal " + type.getInternalName());
                    }
                }
            }
        }
    }

    private void checkMethod(
            ClassNode node,
            String methodName,
            int line,
            Side context,
            String owner,
            String name,
            String descriptor,
            String description) {
        Side side = index.sideOfMethod(owner, name, descriptor);
        report(node, methodName, line, context, side, description);
    }

    private Side sideOfType(String descriptor) {
        String internal = descriptor;
        if (descriptor.startsWith("[")) {
            Type type = Type.getType(descriptor);
            internal = type.getElementType().getInternalName();
        }
        return index.sideOfClass(internal);
    }

    private void report(
            ClassNode node,
            String methodName,
            int line,
            Side context,
            Side side,
            String description) {
        if (side == Side.COMMON || side == context) {
            return;
        }
        violations.add(
                new Violation(
                        node.sourceFile,
                        node.name,
                        methodName,
                        line,
                        description + " [" + side + "-only from " + context + " context]"));
    }

    /** A single cross-side reference found in a method body. */
    public record Violation(
            String sourceFile, String className, String method, int line, String description) {
        @Nonnull
        @Override
        public String toString() {
            String location =
                    (sourceFile == null ? className + ".class" : sourceFile)
                            + (line > 0 ? ":" + line : "");
            return location + ": " + className + "." + method + "() -> " + description;
        }
    }
}
