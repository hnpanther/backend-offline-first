package com.hnp.backendofflinefirst.support;

import com.hnp.backendofflinefirst.domain.AssignmentType;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.dto.LogSheetDto;
import com.hnp.backendofflinefirst.dto.LogSheetEntryDto;
import com.hnp.backendofflinefirst.dto.LogSheetSubmitResult;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.UnitOperator;
import com.hnp.backendofflinefirst.entity.UnitSupervisor;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserRole;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.LocationRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetVoidSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.RoleRepository;
import com.hnp.backendofflinefirst.repository.UnitOperatorRepository;
import com.hnp.backendofflinefirst.repository.UnitSupervisorRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.repository.UserRoleRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.LogSheetService;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * One unit, its people, two pumps with two parameters each, and rounds over them — the plant the
 * scenario tests of a round's end share. Everything goes through the repositories and services the
 * application uses; nothing is stubbed.
 */
public final class RoundScenario {

    private static final AtomicLong SEQUENCE = new AtomicLong(System.nanoTime());

    public final OperationalUnit unit;
    public final User ali;
    public final User reza;
    public final User supervisor;
    public final AssetClass pumps;
    /** Pumps of the round, in order. Parameters: {@code temp} (number, danger over 80) and {@code note} (text). */
    public final List<AssetEntry> assets = new ArrayList<>();

    private final BeanFactory beans;
    private final Location location;

    public RoundScenario(BeanFactory beans, int assetCount) {
        this.beans = beans;
        long now = System.currentTimeMillis();
        unit = unit(null);
        ali = user("علی", "OPERATOR", unit, false);
        reza = user("رضا", "OPERATOR", unit, false);
        supervisor = user("سارا", "SUPERVISOR", unit, true);

        location = new Location();
        location.setCode("RS-LOC-" + SEQUENCE.incrementAndGet());
        location.setName("سالن");
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        bean(LocationRepository.class).saveAndFlush(location);

        pumps = new AssetClass();
        pumps.setName("پمپ " + SEQUENCE.incrementAndGet());
        pumps.setCreatedAt(now);
        pumps.setUpdatedAt(now);
        bean(AssetClassRepository.class).saveAndFlush(pumps);
        field("temp", "دما", "number", 1, Map.of("danger", Map.of("max", 80)));
        field("note", "یادداشت", "text", 2, null);
        for (int i = 1; i <= assetCount; i++) {
            assets.add(asset(i));
        }
    }

    // ------------------------------------------------------------------ people

    public OperationalUnit unit(OperationalUnit parent) {
        long now = System.currentTimeMillis();
        OperationalUnit created = new OperationalUnit();
        created.setCode("RS-U-" + SEQUENCE.incrementAndGet());
        created.setName("واحد " + created.getCode());
        created.setParentId(parent == null ? null : parent.getId());
        created.setCreatedAt(now);
        created.setUpdatedAt(now);
        return bean(OperationalUnitRepository.class).saveAndFlush(created);
    }

    public User user(String fullName, String roleCode, OperationalUnit member, boolean supervises) {
        long now = System.currentTimeMillis();
        User user = new User();
        user.setUsername("rs-" + SEQUENCE.incrementAndGet());
        user.setPersonnelCode("PC-" + SEQUENCE.incrementAndGet());
        user.setFullName(fullName);
        user.setPasswordHash("{noop}x");
        user.setActive(true);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        bean(UserRepository.class).saveAndFlush(user);
        UserRole role = new UserRole();
        role.setUserId(user.getId());
        role.setRoleId(bean(RoleRepository.class).findByCode(roleCode).orElseThrow().getId());
        bean(UserRoleRepository.class).saveAndFlush(role);
        if (supervises) {
            UnitSupervisor link = new UnitSupervisor();
            link.setUnitId(member.getId());
            link.setUserId(user.getId());
            bean(UnitSupervisorRepository.class).saveAndFlush(link);
        } else {
            UnitOperator link = new UnitOperator();
            link.setUnitId(member.getId());
            link.setUserId(user.getId());
            bean(UnitOperatorRepository.class).saveAndFlush(link);
        }
        return user;
    }

    /** The authentication this person has after signing in, with the role's real permissions. */
    public Authentication signIn(User user, String roleCode) {
        Set<String> permissions = Set.copyOf(bean(org.springframework.jdbc.core.JdbcTemplate.class).queryForList("""
                SELECT p.code FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id
                  JOIN roles r ON r.id = rp.role_id WHERE r.code = ?""", String.class, roleCode));
        var principal = TestPrincipals.of(user, Set.of(roleCode), permissions);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
    }

    public <T> T as(User user, String roleCode, Supplier<T> work) {
        var before = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(signIn(user, roleCode));
        SecurityContextHolder.setContext(context);
        try {
            return work.get();
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }

    public void as(User user, String roleCode, Runnable work) {
        as(user, roleCode, () -> {
            work.run();
            return null;
        });
    }

    // ------------------------------------------------------------------ rounds

    /** A round over every pump, held by this person, due in an hour. */
    public LogSheet round(User assignee) {
        return round(unit, assignee, System.currentTimeMillis() + 3_600_000L);
    }

    public LogSheet round(OperationalUnit owner, User assignee, long dueAt) {
        long now = System.currentTimeMillis();
        LogSheet sheet = new LogSheet();
        sheet.setTemplateName("بازدید " + SEQUENCE.incrementAndGet());
        sheet.setScopeSummary("سالن");
        sheet.setOperationalUnitId(owner.getId());
        sheet.setOrigin(GenerationMode.MANUAL);
        sheet.setDueAt(dueAt);
        sheet.setCreatedAt(now - 7_200_000L);
        sheet.setUpdatedAt(now - 7_200_000L);
        if (assignee == null) {
            sheet.setStatus(LogSheetStatus.PENDING);
        } else {
            sheet.setStatus(LogSheetStatus.IN_PROGRESS);
            sheet.setAssigneeUserId(assignee.getId());
            sheet.setAssignmentType(AssignmentType.SELF_CLAIMED);
            sheet.setClaimedAt(now - 60_000L);
            sheet.setStartedAt(now - 60_000L);
        }
        bean(LogSheetRepository.class).saveAndFlush(sheet);
        for (AssetEntry asset : assets) {
            LogSheetEntry entry = new LogSheetEntry();
            entry.setLogSheetId(sheet.getId());
            entry.setAssetId(asset.getId());
            entry.setAssetName(asset.getAssetName());
            entry.setClassId(pumps.getId());
            entry.setFormData(new HashMap<>());
            bean(LogSheetEntryRepository.class).saveAndFlush(entry);
        }
        return sheet;
    }

    /** Puts round-level questions on the round, as generation freezes them. */
    public void ask(LogSheet sheet, FieldDefinitionSnapshot... questions) {
        LogSheet stored = sheet(sheet);
        stored.setSheetFieldDefinitionsSnapshot(List.of(questions));
        bean(LogSheetRepository.class).saveAndFlush(stored);
    }

    public static FieldDefinitionSnapshot question(String key, String label, String dataType, boolean required) {
        FieldDefinition question = new FieldDefinition();
        question.setKey(key);
        question.setLabel(label);
        question.setDataType(dataType);
        question.setRequired(required);
        question.setOrder(1);
        question.setVersion(1);
        return FieldDefinitionSnapshot.from(question);
    }

    /** One reading as a tablet sends it, taken at {@code at}. */
    public LogSheetEntryDto reading(int assetIndex, Map<String, Object> values, long at) {
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(assets.get(assetIndex).getId());
        entry.setAssetName(assets.get(assetIndex).getAssetName());
        entry.setFormData(values == null ? new LinkedHashMap<>() : new LinkedHashMap<>(values));
        entry.setEntrySource("PWA_NFC");
        if (values != null && !values.isEmpty()) {
            entry.setCreatedAt(at);
            entry.setUpdatedAt(at);
        }
        return entry;
    }

    public LogSheetDto submission(LogSheet sheet, long completedAt, Map<String, Object> roundAnswers,
                                  LogSheetEntryDto... entries) {
        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(sheet.getId());
        dto.setLocalId("local-" + SEQUENCE.incrementAndGet());
        dto.setClientActionId("action-" + SEQUENCE.incrementAndGet());
        dto.setCompletedAt(completedAt);
        dto.setEntries(List.of(entries));
        dto.setSheetFormData(roundAnswers);
        return dto;
    }

    public LogSheetSubmitResult submit(User operator, LogSheetDto dto) {
        return as(operator, "OPERATOR", () -> bean(LogSheetService.class).submitBatch(List.of(dto)).getFirst());
    }

    // ------------------------------------------------------------------ what is stored

    public LogSheet sheet(LogSheet sheet) {
        return bean(LogSheetRepository.class).findById(sheet.getId()).orElseThrow();
    }

    public LogSheetEntry entry(LogSheet sheet, int assetIndex) {
        Long assetId = assets.get(assetIndex).getId();
        return bean(LogSheetEntryRepository.class).findByLogSheetId(sheet.getId()).stream()
                .filter(e -> assetId.equals(e.getAssetId())).findFirst().orElseThrow();
    }

    public List<LogSheetVoidSubmission> kept(LogSheet sheet) {
        return bean(LogSheetVoidSubmissionRepository.class).findByLogSheetId(sheet.getId()).stream()
                .sorted(java.util.Comparator.comparing(LogSheetVoidSubmission::getId)).toList();
    }

    public <T> T bean(Class<T> type) {
        return beans.getBean(type);
    }

    private AssetEntry asset(int number) {
        long now = System.currentTimeMillis();
        SubFunction position = new SubFunction();
        position.setCode("RS-SF-" + SEQUENCE.incrementAndGet());
        position.setName("محل " + number);
        position.setTag("RS-TAG-" + SEQUENCE.incrementAndGet());
        position.setCreatedAt(now);
        position.setUpdatedAt(now);
        AssetHierarchyService hierarchy = bean(AssetHierarchyService.class);
        hierarchy.applySubFunctionParent(position, AssetHierarchyService.SCOPE_LOCATION, location.getId());
        position = hierarchy.saveSubFunction(position);
        AssetEntry asset = new AssetEntry();
        asset.setAssetCode("RS-P-" + SEQUENCE.incrementAndGet());
        asset.setAssetName("پمپ " + number);
        asset.setClassId(pumps.getId());
        asset.setSubFunctionId(position.getId());
        asset.setCreatedAt(now);
        asset.setUpdatedAt(now);
        return bean(AssetEntryRepository.class).saveAndFlush(asset);
    }

    /** One more parameter on every pump; before {@link #round} so the round reads it. */
    public void field(String key, String label, String dataType, int order, Map<String, Object> validation) {
        long now = System.currentTimeMillis();
        FieldDefinition field = new FieldDefinition();
        field.setClassId(pumps.getId());
        field.setKey(key);
        field.setLabel(label);
        field.setDataType(dataType);
        field.setOrder(order);
        field.setVersion(1);
        field.setValidation(validation);
        field.setCreatedAt(now);
        field.setUpdatedAt(now);
        bean(FieldDefinitionRepository.class).saveAndFlush(field);
    }
}
