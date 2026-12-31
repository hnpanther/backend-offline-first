package com.hnp.backendofflinefirst.architecture;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Modifying;

import java.io.IOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.DirectMethodHandleDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Architecture rule A-04: which package may use which. The class files are read, so a fully qualified
 * name, a generic type or an annotation counts like an import.
 *
 * <p>The rules hold what the code looks like today and stop it from getting worse. Each exception is
 * named with its reason, and one that is no longer needed fails the test, so the lists only shrink.
 * <b>A failure here is answered by moving the new code, not by adding to a list.</b> docs/architecture.md,
 * «Package boundaries», says where each kind of code belongs.
 */
class PackageBoundariesTest {

    private static final String APP = "com/hnp/backendofflinefirst/";
    private static final Path SOURCES = Path.of("src", "main", "java", "com", "hnp", "backendofflinefirst");
    private static final Pattern APP_NAME = Pattern.compile("com/hnp/backendofflinefirst/([A-Za-z0-9_/]+)");

    /** Spring has to be told where every module's repositories are. */
    private static final String JPA_CONFIG = "config/JpaRepositoriesConfig";

    /**
     * Handlers that write through a repository themselves. All but the last are the oldest pages, whose
     * checks stand in the handler: when one is next changed, its write moves into a service. The last
     * is a single statement on the caller's own session row.
     */
    private static final Set<String> HANDLERS_THAT_WRITE = Set.of(
            "web/AssetClassWebController.create",
            "web/AssetClassWebController.update",
            "web/AssetClassWebController.delete",
            "web/AssetClassWebController.addField",
            "web/AssetClassWebController.updateField",
            "web/AssetClassWebController.setFieldState",
            "web/AssetClassWebController.deleteField",
            "web/LogSheetTemplateWebController.addField",
            "web/LogSheetTemplateWebController.updateField",
            "web/LogSheetTemplateWebController.setFieldState",
            "web/LogSheetTemplateWebController.deleteField",
            "web/LogSheetWebController.addSheetQuestion",
            "web/LogSheetWebController.updateSheetQuestion",
            "web/LogSheetWebController.setSheetQuestionState",
            "web/LogSheetWebController.deleteSheetQuestion",
            "controller/SyncBacklogController.report");

    /** What the published records take from outside: one factory that copies named columns of a file's row. */
    private static final Set<String> PUBLISHED_FROM_OUTSIDE = Set.of(
            "dto/integration/IntegrationLogSheetDetail uses entity/Attachment",
            "dto/integration/IntegrationLogSheetDetail uses domain/AttachmentKind");

    /** The compiled classes by name below {@link #APP}. */
    private static final Map<String, ClassModel> CLASSES = new HashMap<>();
    /** What each class names, itself and its nested classes together, by the outer class. */
    private static final Map<String, Set<String>> USES = new TreeMap<>();

    @BeforeAll
    static void readTheClasses() throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(Path.of("target", "classes").resolve(APP))) {
            files = walk.filter(file -> file.toString().endsWith(".class")).toList();
        }
        for (Path file : files) {
            ClassModel type = ClassFile.of().parse(Files.readAllBytes(file));
            String name = type.thisClass().asInternalName().substring(APP.length());
            CLASSES.put(name, type);
            Set<String> uses = USES.computeIfAbsent(outer(name), key -> new TreeSet<>());
            for (PoolEntry entry : type.constantPool()) {
                if (entry instanceof Utf8Entry text) {
                    Matcher names = APP_NAME.matcher(text.stringValue());
                    while (names.find()) {
                        uses.add(names.group(1));
                    }
                }
            }
        }
        assertThat(USES).as("classes found — the scan itself works").hasSizeGreaterThan(500);
    }

    @Test
    void theRestOfTheApplicationWorksWithoutPrintingAndReporting() {
        for (String module : List.of("printing/", "reporting/")) {
            assertUsers(partOf(module), in(module), Set.of(JPA_CONFIG));
        }
    }

    @Test
    void aModulesRepositoriesAreItsOwn() {
        for (String module : List.of("printing/", "reporting/")) {
            assertUsers(partOf(module), in(module + "repository/"), Set.of(JPA_CONFIG));
        }
        assertUsers(partOf("excuse/"), in("excuse/repository/"), Set.of(JPA_CONFIG,
                // Reads the reason that stands on a printed round.
                "printing/document/PrintDocumentAssembler"));
        assertUsers(partOf("deviceclock/"), in("deviceclock/repository/"), Set.of());
        assertUsers(partOf("otp/"), in("otp/repository/"), Set.of(JPA_CONFIG));
    }

    /** What asks for a picture goes through the gate; the store and the painter are nobody else's. */
    @Test
    void theCaptchaIsUsedThroughItsGate() {
        assertUsers(partOf("captcha/"), name -> in("captcha/image/").test(name) || name.equals("captcha/service/CaptchaStore"),
                Set.of());
    }

    @Test
    void rulesAndTablesKnowNothingOfServicesAndPages() {
        assertUsers(in("service/", "web/", "controller/", "ui/", "config/", "security/", "aspect/",
                        "printing/", "reporting/", "excuse/", "deviceclock/", "otp/", "captcha/", "util/", "audit/", "dto/", "logging/", "storage/",
                        "mapper/", "BackendOfflineFirstApplication"),
                name -> in("service/", "web/", "controller/").test(name)
                        // Pure functions on an answer; they stand in `service` for historical reasons.
                        && !name.equals("service/AttachmentReferences"),
                Set.of());
    }

    @Test
    void servicesKnowNothingOfPagesAndEndpoints() {
        assertUsers(name -> !name.startsWith("service/"), in("web/", "controller/"), Set.of(
                // Throws the integration API's «not found», which that API's own advice answers.
                "service/outbound/OutboundRequestStatusService"));
    }

    /** The published contract: a column or a mobile field must never become part of it by being reused. */
    @Test
    void whatTheIntegrationApiPublishesStandsAlone() {
        Set<String> foreign = new TreeSet<>();
        USES.forEach((name, uses) -> {
            if (name.startsWith("dto/integration/")) {
                uses.stream().filter(used -> !used.startsWith("dto/integration/")).forEach(used -> foreign.add(name + " uses " + used));
            }
        });
        assertThat(foreign).isEqualTo(new TreeSet<>(PUBLISHED_FROM_OUTSIDE));
    }

    @Test
    void pagesAndEndpointsWriteThroughAService() {
        Set<String> writers = new TreeSet<>();
        CLASSES.forEach((name, type) -> {
            if (in("web/", "controller/").test(name)) {
                for (MethodModel method : type.methods()) {
                    if (writesThroughARepository(method)) {
                        writers.add(outer(name) + "." + written(method));
                    }
                }
            }
        });
        assertThat(writers).as("handlers that write through a repository themselves").isEqualTo(new TreeSet<>(HANDLERS_THAT_WRITE));
    }

    /**
     * Issue A-02: what happened is told by the type of an exception, never by its sentence. A sentence
     * is worded for people, and rewording one must not change what a tablet is told.
     */
    @Test
    void nothingIsDecidedFromTheSentenceOfAnException() throws IOException {
        Pattern decision = Pattern.compile("getMessage\\(\\)[^;{}]{0,60}?\\.(startsWith|endsWith|contains|equals|matches)\\(");
        Set<String> found = new TreeSet<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                if (decision.matcher(Files.readString(file)).find()) {
                    found.add(file.getFileName().toString());
                }
            }
        }
        assertThat(found).isEmpty();
    }

    /** Who uses {@code target}, apart from the classes that may: exactly the named exceptions. */
    private static void assertUsers(Predicate<String> mayUse, Predicate<String> target, Set<String> exceptions) {
        Map<String, Set<String>> users = new TreeMap<>();
        USES.forEach((name, uses) -> {
            if (!mayUse.test(name)) {
                Set<String> used = uses.stream().filter(target).collect(Collectors.toCollection(TreeSet::new));
                if (!used.isEmpty()) {
                    users.put(name, used);
                }
            }
        });
        assertThat(users.keySet()).as("classes that use what they may not, and what they use: %s", users)
                .isEqualTo(new TreeSet<>(exceptions));
    }

    /** A module and its own pages, `web/<module>`. */
    private static Predicate<String> partOf(String module) {
        return in(module, "web/" + module);
    }

    private static Predicate<String> in(String... packages) {
        return name -> Stream.of(packages).anyMatch(name::startsWith);
    }

    private static boolean writesThroughARepository(MethodModel method) {
        return method.code().stream().flatMap(code -> code.elementStream()).anyMatch(element -> {
            if (element instanceof InvokeInstruction call) {
                return isWrite(call.owner().asInternalName(), call.name().stringValue());
            }
            // `ids.forEach(repository::deleteById)`
            return element instanceof InvokeDynamicInstruction dynamic && dynamic.bootstrapArgs().stream().anyMatch(argument ->
                    argument instanceof DirectMethodHandleDesc handle && isWrite(
                            handle.owner().descriptorString().replaceAll("^L|;$", ""), handle.methodName()));
        });
    }

    private static boolean isWrite(String owner, String method) {
        if (!owner.startsWith(APP) || !owner.contains("/repository/")) {
            return false;
        }
        return method.startsWith("save") || method.startsWith("delete") || CLASSES.get(owner.substring(APP.length())).methods()
                .stream().anyMatch(m -> m.methodName().equalsString(method)
                        && m.findAttribute(Attributes.runtimeVisibleAnnotations()).stream().flatMap(a -> a.annotations().stream())
                        .anyMatch(a -> a.className().equalsString(Modifying.class.descriptorString())));
    }

    /** The method as written: the body of a lambda belongs to the method it stands in. */
    private static String written(MethodModel method) {
        return method.methodName().stringValue().replaceAll("^lambda\\$(\\w+)\\$\\d+$", "$1");
    }

    private static String outer(String name) {
        int nested = name.indexOf('$');
        return nested < 0 ? name : name.substring(0, nested);
    }
}
