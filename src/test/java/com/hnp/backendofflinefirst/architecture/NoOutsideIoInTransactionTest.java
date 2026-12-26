package com.hnp.backendofflinefirst.architecture;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.Attributes;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.DirectMethodHandleDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Architecture rule A-01: no {@code @Transactional} method reads or writes a stored file or calls
 * another server, itself or through anything it calls.
 *
 * <p>A transaction holds a connection of a pool of ten. A bucket or a receiver that answers slowly then
 * takes one for as long as it likes, and ten photographs at once stop every request of the plant
 * (issue R-48). The class files are followed rather than the source, so a call behind three private
 * methods, a lambda or an interface is found as well.
 *
 * <p>What it does not see: a transaction opened by hand with a {@code TransactionTemplate}. Those are
 * few, and each says beside it what may not happen inside. Deleting a stored file is not covered
 * either: it is one small request, made after the commit that removed the row.
 */
class NoOutsideIoInTransactionTest {

    private static final String APP = "com/hnp/backendofflinefirst/";
    private static final String BLOB_STORE = APP + "storage/BlobStore";
    private static final Set<String> STORE_IO = Set.of("put", "putFile", "open", "exists", "existing", "forEach");

    /** A transactional method that may, and why. An entry that is no longer needed fails the test. */
    private static final Map<String, String> ALLOWED = Map.of(
            "service/importjob/ImportJobService.recoverStaleRunningJobs",
            "runs once at start, before the server takes requests");

    /** Methods that only hand work to another thread, which has no part in the caller's transaction. */
    private static final Set<String> HANDED_OVER = Set.of(
            APP + "service/alarm/AlarmWebhookDispatcher.nudge()V",
            APP + "service/outbound/NeedActionDelivery.nudgeNow()V");

    private final Map<String, ClassModel> classes = new HashMap<>();
    private final Map<String, Set<String>> implementers = new HashMap<>();

    @Test
    void noTransactionWaitsForTheStoreOrForAnotherServer() throws IOException {
        load(Path.of("target", "classes"));

        Set<String> broken = new TreeSet<>();
        Set<String> usedExceptions = new HashSet<>();
        int transactional = 0;
        for (ClassModel type : classes.values()) {
            for (MethodModel method : type.methods()) {
                if (!opensTransaction(type, method)) {
                    continue;
                }
                transactional++;
                String path = pathToOutsideIo(key(type, method));
                if (path == null) {
                    continue;
                }
                String name = name(type).substring(APP.length()) + "." + method.methodName().stringValue();
                if (ALLOWED.containsKey(name)) {
                    usedExceptions.add(name);
                } else {
                    broken.add(name + "  →  " + path);
                }
            }
        }

        assertThat(HANDED_OVER).as("the methods named above still exist").allMatch(name -> find(name) != null);
        assertThat(transactional).as("transactional methods found — the scan itself works").isGreaterThan(200);
        assertThat(broken).as("@Transactional methods that wait for a file store or another server").isEmpty();
        assertThat(usedExceptions).as("exceptions still needed").isEqualTo(ALLOWED.keySet());
    }

    private void load(Path root) throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root.resolve(APP))) {
            files = walk.filter(file -> file.toString().endsWith(".class")).toList();
        }
        for (Path file : files) {
            ClassModel type = ClassFile.of().parse(Files.readAllBytes(file));
            classes.put(name(type), type);
        }
        for (ClassModel type : classes.values()) {
            type.interfaces().forEach(i -> implementers.computeIfAbsent(i.asInternalName(), k -> new HashSet<>()).add(name(type)));
            type.superclass().ifPresent(s -> implementers.computeIfAbsent(s.asInternalName(), k -> new HashSet<>()).add(name(type)));
        }
    }

    /** The calls that lead from a method to the outside, or null when none does. */
    private String pathToOutsideIo(String start) {
        Deque<List<String>> waiting = new ArrayDeque<>(List.of(List.of(start)));
        Set<String> seen = new HashSet<>(Set.of(start));
        while (!waiting.isEmpty()) {
            List<String> path = waiting.poll();
            for (String[] call : callsOf(path.getLast())) {
                if (isOutsideIo(call[0], call[1])) {
                    return String.join(" → ", path.subList(1, path.size()).stream().map(NoOutsideIoInTransactionTest::shorter).toList())
                            + " → " + shorter(call[0] + "." + call[1]);
                }
                for (String target : targets(call)) {
                    if (!HANDED_OVER.contains(target) && seen.add(target)) {
                        List<String> longer = new ArrayList<>(path);
                        longer.add(target);
                        waiting.add(longer);
                    }
                }
            }
        }
        return null;
    }

    private static boolean isOutsideIo(String owner, String method) {
        return owner.equals(BLOB_STORE) && STORE_IO.contains(method)
                || owner.equals("java/net/http/HttpClient") && method.startsWith("send");
    }

    private List<String[]> callsOf(String method) {
        MethodModel model = find(method);
        CodeModel code = model == null ? null : model.code().orElse(null);
        List<String[]> calls = new ArrayList<>();
        if (code == null) {
            return calls;
        }
        code.forEach(element -> {
            if (element instanceof InvokeInstruction call) {
                calls.add(new String[]{call.owner().asInternalName(), call.name().stringValue(), call.type().stringValue()});
            } else if (element instanceof InvokeDynamicInstruction dynamic) {
                // A lambda or a method reference: what it names may run here.
                dynamic.bootstrapArgs().forEach(argument -> {
                    if (argument instanceof DirectMethodHandleDesc handle) {
                        String owner = handle.owner().descriptorString();
                        calls.add(new String[]{owner.substring(1, owner.length() - 1), handle.methodName(), handle.lookupDescriptor()});
                    }
                });
            }
        });
        return calls;
    }

    /** The application's own methods a call may reach: the named one, inherited ones and overriding ones. */
    private Set<String> targets(String[] call) {
        Set<String> found = new HashSet<>();
        if (!call[0].startsWith(APP)) {
            return found;
        }
        for (String type = call[0]; type != null && classes.containsKey(type);
             type = classes.get(type).superclass().map(s -> s.asInternalName()).orElse(null)) {
            String key = type + "." + call[1] + call[2];
            if (find(key) != null) {
                found.add(key);
                break;
            }
        }
        Deque<String> below = new ArrayDeque<>(implementers.getOrDefault(call[0], Set.of()));
        while (!below.isEmpty()) {
            String type = below.poll();
            String key = type + "." + call[1] + call[2];
            if (find(key) != null) {
                found.add(key);
            }
            below.addAll(implementers.getOrDefault(type, Set.of()));
        }
        return found;
    }

    private MethodModel find(String key) {
        int dot = key.indexOf('.');
        ClassModel type = classes.get(key.substring(0, dot));
        return type == null ? null : type.methods().stream()
                .filter(m -> key.equals(key(type, m))).findFirst().orElse(null);
    }

    private static boolean opensTransaction(ClassModel type, MethodModel method) {
        if (method.code().isEmpty() || method.methodName().stringValue().startsWith("<")) {
            return false;
        }
        Boolean own = transactional(method.findAttribute(Attributes.runtimeVisibleAnnotations()).orElse(null));
        if (own != null) {
            return own;
        }
        boolean isPublic = method.flags().has(java.lang.reflect.AccessFlag.PUBLIC);
        return isPublic && Boolean.TRUE.equals(transactional(type.findAttribute(Attributes.runtimeVisibleAnnotations()).orElse(null)));
    }

    /** Null without the annotation; false when it says to run without a transaction. */
    private static Boolean transactional(RuntimeVisibleAnnotationsAttribute annotations) {
        if (annotations == null) {
            return null;
        }
        return annotations.annotations().stream()
                .filter(a -> a.className().stringValue().equals(Transactional.class.descriptorString()))
                .findFirst()
                .map(a -> a.elements().stream().noneMatch(e -> e.name().stringValue().equals("propagation")
                        && Set.of(Propagation.NOT_SUPPORTED.name(), Propagation.NEVER.name(), Propagation.SUPPORTS.name())
                        .stream().anyMatch(p -> e.value().toString().contains(p))))
                .orElse(null);
    }

    private static String name(ClassModel type) {
        return type.thisClass().asInternalName();
    }

    private static String key(ClassModel type, MethodModel method) {
        return name(type) + "." + method.methodName().stringValue() + method.methodType().stringValue();
    }

    private static String shorter(String key) {
        String withoutTypes = key.contains("(") ? key.substring(0, key.indexOf('(')) : key;
        return withoutTypes.substring(withoutTypes.lastIndexOf('/') + 1);
    }
}
