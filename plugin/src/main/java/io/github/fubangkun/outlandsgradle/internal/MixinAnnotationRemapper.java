package io.github.fubangkun.outlandsgradle.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;

/**
 * Rewrites mixin metadata from MCP to SRG in addition to the normal bytecode remapping.
 *
 * <p>Outlands runs the game with SRG names. Mixin annotations store member names as strings, so
 * they are invisible to ASM's normal remapper. This class covers the selector-bearing annotations
 * used by Mixin and MixinExtras:
 *
 * <ul>
 *   <li>{@code method} / {@code field} selectors
 *   <li>{@code @At(target = ...)} including nested {@code @At} inside {@code @Slice}
 *   <li>{@code @Accessor} / {@code @Invoker} values
 *   <li>{@code @Desc} values and the {@code @Next} links chained to them, the typed selectors of
 *       the Mixin fork Outlands ships
 *   <li>{@code @Shadow} / {@code @Overwrite} member declarations and the mixin's references to
 *       them, including shadow prefixes
 *   <li>{@code @Mixin(targets = ...)} class names (identical in 1.12.2, handled for completeness)
 * </ul>
 *
 * <p>A mixin that opts out with {@code remap = false} keeps its selectors as written; only the
 * bytecode it contains is remapped.
 */
final class MixinAnnotationRemapper {
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String DESC = "Lorg/spongepowered/asm/mixin/injection/Desc;";

    private MixinAnnotationRemapper() {}

    static byte[] remap(
            byte[] input, Remapper remapper, MappingSet mappings, boolean remapMixinSelectors) {
        if (!remapMixinSelectors) {
            return remapPlain(input, remapper);
        }

        ClassNode original = new ClassNode();
        new ClassReader(input).accept(original, 0);
        List<String> targets = mixinTargets(original);
        if (targets.isEmpty() || remapDisabled(original)) {
            return remapPlain(input, remapper);
        }

        ClassNode node = new ClassNode();
        new ClassReader(input).accept(new ClassRemapper(node, remapper), 0);

        List<AnnotationNode> allAnnotations = new ArrayList<>();
        collectAnnotations(node.visibleAnnotations, node.invisibleAnnotations, allAnnotations);
        for (MethodNode method : node.methods) {
            collectAnnotations(
                    method.visibleAnnotations, method.invisibleAnnotations, allAnnotations);
        }
        for (FieldNode field : node.fields) {
            collectAnnotations(
                    field.visibleAnnotations, field.invisibleAnnotations, allAnnotations);
        }
        for (AnnotationNode annotation : allAnnotations) {
            remapAnnotation(annotation, targets, mappings);
        }

        ShadowMemberRemap shadowRemap = remapSpecialMembers(original, node, targets, mappings);
        remapShadowReferences(node, shadowRemap);
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] remapPlain(byte[] input, Remapper remapper) {
        ClassNode node = new ClassNode();
        new ClassReader(input).accept(new ClassRemapper(node, remapper), 0);
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static List<String> mixinTargets(ClassNode node) {
        List<String> targets = new ArrayList<>();
        collectMixinTargets(node.visibleAnnotations, targets);
        collectMixinTargets(node.invisibleAnnotations, targets);
        return targets;
    }

    private static void collectMixinTargets(
            List<AnnotationNode> annotations, List<String> targets) {
        for (Object value : mixinValues(annotations, "value")) {
            collectTypes(value, targets);
        }
        for (Object value : mixinValues(annotations, "targets")) {
            collectNames(value, targets);
        }
    }

    private static boolean remapDisabled(ClassNode node) {
        for (Object value :
                mixinValues(concat(node.visibleAnnotations, node.invisibleAnnotations), "remap")) {
            return Boolean.FALSE.equals(value);
        }
        return false;
    }

    /** The values a {@code @Mixin} annotation gives to one of its members, at most one. */
    private static List<Object> mixinValues(List<AnnotationNode> annotations, String key) {
        List<Object> result = new ArrayList<>();
        if (annotations == null) {
            return result;
        }
        for (AnnotationNode annotation : annotations) {
            if (!MIXIN.equals(annotation.desc) || annotation.values == null) {
                continue;
            }
            for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
                if (key.equals(annotation.values.get(i))) {
                    result.add(annotation.values.get(i + 1));
                }
            }
        }
        return result;
    }

    private static List<AnnotationNode> concat(
            List<AnnotationNode> first, List<AnnotationNode> second) {
        List<AnnotationNode> result = new ArrayList<>();
        if (first != null) {
            result.addAll(first);
        }
        if (second != null) {
            result.addAll(second);
        }
        return result;
    }

    private static void collectTypes(Object value, List<String> targets) {
        if (value instanceof Type type) {
            targets.add(type.getInternalName());
        } else if (value instanceof List<?> list) {
            for (Object element : list) {
                collectTypes(element, targets);
            }
        }
    }

    private static void collectNames(Object value, List<String> targets) {
        if (value instanceof String name) {
            targets.add(name.replace('.', '/'));
        } else if (value instanceof List<?> list) {
            for (Object element : list) {
                collectNames(element, targets);
            }
        }
    }

    private static void collectAnnotations(
            List<AnnotationNode> visible,
            List<AnnotationNode> invisible,
            List<AnnotationNode> output) {
        if (visible != null) {
            output.addAll(visible);
        }
        if (invisible != null) {
            output.addAll(invisible);
        }
    }

    private static void remapAnnotation(
            AnnotationNode annotation, List<String> targets, MappingSet mappings) {
        if (annotation.values == null) {
            return;
        }
        boolean mixinAnnotation = isMixinAnnotation(annotation.desc);
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            String key = (String) annotation.values.get(i);
            Object value = annotation.values.get(i + 1);

            if (mixinAnnotation) {
                if ("method".equals(key)) {
                    annotation.values.set(i + 1, remapValue(value, targets, mappings, Kind.METHOD));
                } else if ("field".equals(key)) {
                    annotation.values.set(i + 1, remapValue(value, targets, mappings, Kind.FIELD));
                } else if (AT.equals(annotation.desc) && "target".equals(key)) {
                    annotation.values.set(i + 1, remapValue(value, targets, mappings, Kind.AT));
                } else if (ACCESSOR.equals(annotation.desc) && "value".equals(key)) {
                    annotation.values.set(i + 1, remapValue(value, targets, mappings, Kind.FIELD));
                } else if (INVOKER.equals(annotation.desc) && "value".equals(key)) {
                    annotation.values.set(i + 1, remapValue(value, targets, mappings, Kind.METHOD));
                } else if (DESC.equals(annotation.desc) && "value".equals(key)) {
                    annotation.values.set(i + 1, remapDescName(annotation, targets, mappings));
                } else if (DESC.equals(annotation.desc) && "next".equals(key)) {
                    remapNext(value, memberType(annotation, "ret"), mappings);
                }
            }

            remapNested(value, targets, mappings);
        }
    }

    /**
     * Rewrites the member name of a {@code @Desc}, for example {@code @At(value = "INVOKE", desc
     * = @Desc(value = "getMinecraft", ret = Minecraft.class))}. Its {@code owner} names the class
     * to look in; without one that is the target of the mixin.
     */
    private static Object remapDescName(
            AnnotationNode desc, List<String> targets, MappingSet mappings) {
        Object value = member(desc, "value");
        if (!(value instanceof String name)) {
            return value;
        }
        Type owner = memberType(desc, "owner");
        List<String> owners = owner == null ? targets : List.of(owner.getInternalName());
        for (String candidate : owners) {
            String mapped = mappings.mapMethodToSrg(candidate, name, descriptor(desc));
            if (!mapped.equals(name)) {
                return mapped;
            }
        }
        return value;
    }

    /** A {@code @Next} link names a member of the type the link before it returns. */
    private static void remapNext(Object value, Type owner, MappingSet mappings) {
        Type returns = owner;
        if (!(value instanceof List<?> links)) {
            return;
        }
        for (Object link : links) {
            if (!(link instanceof AnnotationNode next)) {
                continue;
            }
            Object name = member(next, "name");
            if (returns != null && name instanceof String string) {
                String mapped =
                        mappings.mapMethodToSrg(
                                returns.getInternalName(), string, descriptor(next));
                if (!mapped.equals(string)) {
                    setMember(next, mapped);
                }
            }
            returns = memberType(next, "ret");
        }
    }

    /**
     * The method descriptor a {@code @Desc} or {@code @Next} spells out with {@code args} and
     * {@code ret}.
     */
    private static String descriptor(AnnotationNode node) {
        List<Type> args = new ArrayList<>();
        Object value = member(node, "args");
        if (value instanceof List<?> list) {
            for (Object element : list) {
                if (element instanceof Type type) {
                    args.add(type);
                }
            }
        }
        Type returns = memberType(node, "ret");
        return Type.getMethodType(
                        returns == null ? Type.VOID_TYPE : returns, args.toArray(new Type[0]))
                .getDescriptor();
    }

    /** The value a member of an annotation was given, or null when it was left at its default. */
    private static Object member(AnnotationNode annotation, String key) {
        if (annotation.values == null) {
            return null;
        }
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            if (key.equals(annotation.values.get(i))) {
                return annotation.values.get(i + 1);
            }
        }
        return null;
    }

    private static Type memberType(AnnotationNode annotation, String key) {
        Object value = member(annotation, key);
        return value instanceof Type type ? type : null;
    }

    private static void setMember(AnnotationNode annotation, Object value) {
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            if ("name".equals(annotation.values.get(i))) {
                annotation.values.set(i + 1, value);
                return;
            }
        }
    }

    private static boolean isMixinAnnotation(String descriptor) {
        return descriptor.startsWith("Lorg/spongepowered/asm/mixin/")
                || descriptor.startsWith("Lcom/llamalad7/mixinextras/");
    }

    private static void remapNested(Object value, List<String> targets, MappingSet mappings) {
        if (value instanceof AnnotationNode nested) {
            remapAnnotation(nested, targets, mappings);
        } else if (value instanceof List<?> list) {
            for (Object element : list) {
                remapNested(element, targets, mappings);
            }
        }
    }

    private static Object remapValue(
            Object value, List<String> targets, MappingSet mappings, Kind kind) {
        if (value instanceof String selector) {
            return remapSelector(selector, targets, mappings, kind);
        }
        if (value instanceof List<?> list) {
            List<Object> result = new ArrayList<>(list.size());
            for (Object element : list) {
                result.add(remapValue(element, targets, mappings, kind));
            }
            return result;
        }
        return value;
    }

    private static String remapSelector(
            String selector, List<String> targets, MappingSet mappings, Kind kind) {
        String trimmed = selector.trim();
        if (trimmed.isEmpty()) {
            return selector;
        }
        if (kind == Kind.AT) {
            return remapAtTarget(trimmed, targets, mappings);
        }
        Selector parsed = kind == Kind.FIELD ? parseField(trimmed) : parseMethod(trimmed);
        String mapped = mapName(parsed, targets, mappings, kind);
        if (mapped == null || mapped.equals(parsed.name())) {
            return selector;
        }
        return rebuild(parsed, mapped, kind);
    }

    private static String remapAtTarget(String target, List<String> targets, MappingSet mappings) {
        Kind kind;
        if (target.indexOf('(') >= 0) {
            kind = Kind.METHOD;
        } else if (target.indexOf(':') >= 0) {
            kind = Kind.FIELD;
        } else {
            kind = Kind.METHOD;
        }

        Selector parsed = kind == Kind.FIELD ? parseField(target) : parseMethod(target);
        String mapped = mapName(parsed, targets, mappings, kind);
        if (mapped != null && !mapped.equals(parsed.name())) {
            return rebuild(parsed, mapped, kind);
        }

        // A target without a descriptor may refer to either a method or a field.
        if (kind == Kind.METHOD && target.indexOf(':') < 0) {
            Selector field = parseField(target);
            String fieldMapped = mapName(field, targets, mappings, Kind.FIELD);
            if (fieldMapped != null && !fieldMapped.equals(field.name())) {
                return rebuild(field, fieldMapped, Kind.FIELD);
            }
        }
        return target;
    }

    private static String mapName(
            Selector selector, List<String> targets, MappingSet mappings, Kind kind) {
        List<String> owners = selector.owner() == null ? targets : List.of(selector.owner());
        for (String owner : owners) {
            String mapped =
                    kind == Kind.FIELD
                            ? mappings.mapFieldToSrg(owner, selector.name(), selector.descriptor())
                            : mappings.mapMethodToSrg(
                                    owner, selector.name(), selector.descriptor());
            if (!mapped.equals(selector.name())) {
                return mapped;
            }
        }
        // Nothing in the target's hierarchy has that name, so it is not a game member.
        return selector.name();
    }

    private static Selector parseMethod(String selector) {
        String owner = null;
        String body = selector;
        if (body.startsWith("L") && body.indexOf(';') > 1) {
            int end = body.indexOf(';');
            owner = body.substring(1, end);
            body = body.substring(end + 1);
        }
        int paren = body.indexOf('(');
        if (paren >= 0) {
            return new Selector(owner, body.substring(0, paren), body.substring(paren));
        }
        return new Selector(owner, body, null);
    }

    private static Selector parseField(String selector) {
        String owner = null;
        String body = selector;
        if (body.startsWith("L") && body.indexOf(';') > 1) {
            int end = body.indexOf(';');
            owner = body.substring(1, end);
            body = body.substring(end + 1);
        }
        int colon = body.indexOf(':');
        if (colon >= 0) {
            return new Selector(owner, body.substring(0, colon), body.substring(colon + 1));
        }
        return new Selector(owner, body, null);
    }

    private static String rebuild(Selector selector, String name, Kind kind) {
        String member =
                kind == Kind.FIELD
                        ? name + (selector.descriptor() == null ? "" : ":" + selector.descriptor())
                        : name + (selector.descriptor() == null ? "" : selector.descriptor());
        return selector.owner() == null ? member : "L" + selector.owner() + ";" + member;
    }

    /**
     * Rewrites declarations annotated with {@code @Shadow} or {@code @Overwrite}. These members
     * carry the target's name as their own name, which needs the target owner to disambiguate
     * overloads; the generic remapper only sees the mixin class as owner.
     *
     * <p>Returns the performed renames so references inside the mixin can be rewritten too.
     */
    private static ShadowMemberRemap remapSpecialMembers(
            ClassNode original, ClassNode remapped, List<String> targets, MappingSet mappings) {
        Map<String, String> fields = new HashMap<>();
        Map<String, String> methods = new HashMap<>();

        int methodCount = Math.min(original.methods.size(), remapped.methods.size());
        for (int i = 0; i < methodCount; i++) {
            MethodNode source = original.methods.get(i);
            MethodNode target = remapped.methods.get(i);
            AnnotationNode shadow =
                    findAnnotation(source.visibleAnnotations, source.invisibleAnnotations, SHADOW);
            AnnotationNode overwrite =
                    findAnnotation(
                            source.visibleAnnotations, source.invisibleAnnotations, OVERWRITE);
            if (shadow == null && overwrite == null) {
                continue;
            }
            String prefix = shadow == null ? "" : stringValue(shadow);
            String name = source.name;
            if (!prefix.isEmpty() && name.startsWith(prefix)) {
                name = name.substring(prefix.length());
            }
            String mapped = mapMember(targets, name, source.desc, mappings, Kind.METHOD);
            if (mapped != null) {
                target.name = prefix + mapped;
                methods.put(source.name + "\u0000" + source.desc, target.name);
            }
        }

        int fieldCount = Math.min(original.fields.size(), remapped.fields.size());
        for (int i = 0; i < fieldCount; i++) {
            FieldNode source = original.fields.get(i);
            FieldNode target = remapped.fields.get(i);
            AnnotationNode shadow =
                    findAnnotation(source.visibleAnnotations, source.invisibleAnnotations, SHADOW);
            if (shadow == null) {
                continue;
            }
            String prefix = stringValue(shadow);
            String name = source.name;
            if (!prefix.isEmpty() && name.startsWith(prefix)) {
                name = name.substring(prefix.length());
            }
            String mapped = mapMember(targets, name, source.desc, mappings, Kind.FIELD);
            if (mapped != null) {
                target.name = prefix + mapped;
                fields.put(source.name + "\u0000" + source.desc, target.name);
            }
        }

        return new ShadowMemberRemap(fields, methods);
    }

    /**
     * Rewrites the mixin's references to its own shadow members. Renaming only the declaration
     * would leave the merged method bodies pointing at the MCP name while the target exposes the
     * SRG name.
     */
    private static void remapShadowReferences(ClassNode node, ShadowMemberRemap remap) {
        if (remap.fields.isEmpty() && remap.methods.isEmpty()) {
            return;
        }
        String self = node.name;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof FieldInsnNode field && self.equals(field.owner)) {
                    String mapped = remap.fields.get(field.name + "\u0000" + field.desc);
                    if (mapped != null) {
                        field.name = mapped;
                    }
                } else if (instruction instanceof MethodInsnNode call && self.equals(call.owner)) {
                    String mapped = remap.methods.get(call.name + "\u0000" + call.desc);
                    if (mapped != null) {
                        call.name = mapped;
                    }
                }
            }
        }
    }

    private static String mapMember(
            List<String> targets, String name, String descriptor, MappingSet mappings, Kind kind) {
        for (String target : targets) {
            String mapped =
                    kind == Kind.FIELD
                            ? mappings.mapFieldToSrg(target, name, descriptor)
                            : mappings.mapMethodToSrg(target, name, descriptor);
            if (!mapped.equals(name)) {
                return mapped;
            }
        }
        return null;
    }

    private static AnnotationNode findAnnotation(
            List<AnnotationNode> visible, List<AnnotationNode> invisible, String descriptor) {
        if (visible != null) {
            for (AnnotationNode annotation : visible) {
                if (descriptor.equals(annotation.desc)) {
                    return annotation;
                }
            }
        }
        if (invisible != null) {
            for (AnnotationNode annotation : invisible) {
                if (descriptor.equals(annotation.desc)) {
                    return annotation;
                }
            }
        }
        return null;
    }

    private static String stringValue(AnnotationNode annotation) {
        if (annotation.values == null) {
            return "";
        }
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            if ("prefix".equals(annotation.values.get(i))) {
                Object value = annotation.values.get(i + 1);
                return value instanceof String string ? string : "";
            }
        }
        return "";
    }

    private enum Kind {
        METHOD,
        FIELD,
        AT
    }

    private record ShadowMemberRemap(Map<String, String> fields, Map<String, String> methods) {}

    private record Selector(String owner, String name, String descriptor) {}
}
