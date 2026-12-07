package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.DeviceStatus;
import com.hnp.backendofflinefirst.domain.TabletChannel;
import com.hnp.backendofflinefirst.domain.TabletClass;
import com.hnp.backendofflinefirst.domain.TabletInventoryEventType;
import com.hnp.backendofflinefirst.domain.TabletLifecycle;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.dto.TabletInventoryForm;
import com.hnp.backendofflinefirst.entity.Device;
import com.hnp.backendofflinefirst.entity.MobileInventoryEnrolment;
import com.hnp.backendofflinefirst.entity.MobileInventoryEvent;
import com.hnp.backendofflinefirst.entity.MobileInventoryItem;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.DeviceRepository;
import com.hnp.backendofflinefirst.repository.MobileInventoryEnrolmentRepository;
import com.hnp.backendofflinefirst.repository.MobileInventoryEventRepository;
import com.hnp.backendofflinefirst.repository.MobileInventoryItemRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The physical tablet register. Enrolment approval, revocation and wipe stay in
 * {@link DeviceEnrollmentService}: linking a row here never issues a wipe, and revoking a
 * credential never deletes the inventory row.
 */
@Service
@RequiredArgsConstructor
public class TabletInventoryService {

    public static final int TIMELINE_LIMIT = 50;
    private static final int OPTION_LIMIT = 30;

    private final MobileInventoryItemRepository items;
    private final MobileInventoryEnrolmentRepository enrolments;
    private final MobileInventoryEventRepository events;
    private final OperationalUnitRepository units;
    private final UserRepository users;
    private final DeviceRepository devices;
    private final OperationalUnitScopeService scope;
    private final AppSettingsService appSettings;

    /** Which enrolled credential a physical tablet is bound to, for the devices page. */
    public record DeviceInventoryLink(long itemId, String tag) {}

    @Transactional(readOnly = true)
    public Page<MobileInventoryItem> page(String q, Pageable pageable) {
        String term = q == null ? "" : q.trim();
        if (!SecurityUtils.isUnitScopedOnly()) {
            return items.search(term, false, List.of(-1L), pageable);
        }
        Set<Long> visible = scope.getAccessibleUnitIds(SecurityUtils.currentUserId());
        if (visible.isEmpty()) {
            return Page.empty(pageable);
        }
        return items.search(term, true, visible, pageable);
    }

    @Transactional(readOnly = true)
    public MobileInventoryItem getVisible(long id) {
        MobileInventoryItem item = items.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Tablet not found."));
        requireVisible(item);
        return item;
    }

    @Transactional(readOnly = true)
    public List<MobileInventoryEvent> timeline(long inventoryId) {
        return events.findTop50ByInventoryIdOrderByOccurredAtDescIdDesc(inventoryId);
    }

    @Transactional(readOnly = true)
    public MobileInventoryEnrolment activeLink(long inventoryId) {
        return enrolments.findByInventoryIdAndUnlinkedAtIsNull(inventoryId).orElse(null);
    }

    @Transactional(readOnly = true)
    public Map<Long, MobileInventoryEnrolment> activeLinks(Collection<Long> inventoryIds) {
        if (inventoryIds == null || inventoryIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, MobileInventoryEnrolment> byItem = new LinkedHashMap<>();
        for (MobileInventoryEnrolment link : enrolments.findByInventoryIdInAndUnlinkedAtIsNull(inventoryIds)) {
            byItem.put(link.getInventoryId(), link);
        }
        return byItem;
    }

    @Transactional(readOnly = true)
    public Map<Long, DeviceInventoryLink> linksForDevices(Collection<Long> deviceIds) {
        if (deviceIds == null || deviceIds.isEmpty()) {
            return Map.of();
        }
        List<MobileInventoryEnrolment> links = enrolments.findByDeviceIdInAndUnlinkedAtIsNull(deviceIds);
        if (links.isEmpty()) {
            return Map.of();
        }
        List<Long> itemIds = links.stream().map(MobileInventoryEnrolment::getInventoryId).toList();
        Map<Long, String> tags = new LinkedHashMap<>();
        items.findAllById(itemIds).forEach(item -> tags.put(item.getId(), item.getTag()));
        Map<Long, DeviceInventoryLink> byDevice = new LinkedHashMap<>();
        for (MobileInventoryEnrolment link : links) {
            String tag = tags.get(link.getInventoryId());
            if (tag != null) {
                byDevice.put(link.getDeviceId(), new DeviceInventoryLink(link.getInventoryId(), tag));
            }
        }
        return byDevice;
    }

    @Transactional
    public MobileInventoryItem create(TabletInventoryForm form, long actorId, long now) {
        Normalized spec = normalize(form, true);
        requireAssignable(spec.unitId());
        requireCustodian(spec.custodianId());
        requireUnique(spec, -1L);
        MobileInventoryItem item = new MobileInventoryItem();
        apply(item, spec);
        item.setRowVersion(0);
        item.setCreatedAt(now);
        item.setUpdatedAt(now);
        item.setCreatedByUserId(actorId);
        MobileInventoryItem created = items.save(item);
        record(created.getId(), TabletInventoryEventType.CREATED, actorId, now, null, null, event -> {
            event.setUnitAfterId(created.getOperationalUnitId());
            event.setUnitAfterName(unitName(created.getOperationalUnitId()));
            event.setCustodianAfterId(created.getCustodianUserId());
            event.setLifecycleAfter(created.getLifecycle());
        });
        return created;
    }

    @Transactional
    public void update(long id, TabletInventoryForm form, long actorId, long now) {
        MobileInventoryItem item = locked(id);
        requireVisible(item);
        requireVersion(item, form.getExpectedVersion());
        if (form.getTag() != null && !form.getTag().isBlank()
                && !item.getTag().equals(normalizeTag(form.getTag()))) {
            throw new IllegalArgumentException("A tablet's inventory tag cannot be changed.");
        }
        Normalized spec = normalize(form, false);
        spec = new Normalized(item.getTag(), spec.name(), spec.deviceClass(), spec.manufacturer(),
                spec.model(), spec.serial(), spec.hasSim(), spec.simSerial(), spec.imei1(), spec.imei2(),
                spec.channel(), spec.version(), spec.unitId(), spec.custodianId(), spec.lifecycle(), spec.notes());
        requireAssignable(spec.unitId());
        requireCustodian(spec.custodianId());
        requireUnique(spec, id);

        boolean specs = specsDiffer(item, spec);
        boolean unitChanged = !Objects.equals(item.getOperationalUnitId(), spec.unitId());
        boolean custodianChanged = !Objects.equals(item.getCustodianUserId(), spec.custodianId());
        boolean lifecycleChanged = item.getLifecycle() != spec.lifecycle();
        Long unitBefore = item.getOperationalUnitId();
        String unitBeforeName = unitName(unitBefore);
        Long custodianBefore = item.getCustodianUserId();
        TabletLifecycle lifecycleBefore = item.getLifecycle();
        Long unitAfter = spec.unitId();
        String unitAfterName = unitName(unitAfter);
        Long custodianAfter = spec.custodianId();
        TabletLifecycle lifecycleAfter = spec.lifecycle();

        apply(item, spec);
        item.setUpdatedAt(now);
        item.setRowVersion(item.getRowVersion() + 1);
        items.save(item);

        if (specs) {
            record(id, TabletInventoryEventType.SPECS_CHANGED, actorId, now, null, null, event -> { });
        }
        if (unitChanged) {
            record(id, TabletInventoryEventType.TRANSFERRED, actorId, now, null, null, event -> {
                event.setUnitBeforeId(unitBefore);
                event.setUnitBeforeName(unitBeforeName);
                event.setUnitAfterId(unitAfter);
                event.setUnitAfterName(unitAfterName);
            });
        }
        if (custodianChanged) {
            record(id, TabletInventoryEventType.CUSTODIAN_CHANGED, actorId, now, null, null, event -> {
                event.setCustodianBeforeId(custodianBefore);
                event.setCustodianAfterId(custodianAfter);
            });
        }
        if (lifecycleChanged) {
            record(id, TabletInventoryEventType.LIFECYCLE_CHANGED, actorId, now, null, null, event -> {
                event.setLifecycleBefore(lifecycleBefore);
                event.setLifecycleAfter(lifecycleAfter);
            });
        }
    }

    /**
     * Bind or clear the enrolment credential. {@code deviceId} null clears it.
     * Refused while enrolment is switched off, and never revokes or wipes the credential.
     */
    @Transactional
    public void link(long id, Long deviceId, Long expectedVersion, long actorId, long now) {
        if (!appSettings.isDeviceEnrollmentEnabled()) {
            throw new IllegalStateException(
                    "Device enrolment is off, so a tablet cannot be linked to an enrolled device.");
        }
        MobileInventoryItem item = locked(id);
        requireVisible(item);
        MobileInventoryEnrolment current = enrolments.findByInventoryIdAndUnlinkedAtIsNull(id).orElse(null);
        Long currentDevice = current == null ? null : current.getDeviceId();
        if (Objects.equals(currentDevice, deviceId)) {
            return;
        }
        requireVersion(item, expectedVersion);
        if (deviceId != null) {
            Device device = devices.findById(deviceId)
                    .orElseThrow(() -> new IllegalArgumentException("Enrolled device not found."));
            if (device.getStatus() != DeviceStatus.APPROVED) {
                throw new IllegalArgumentException("Only an approved device can be linked.");
            }
            if (enrolments.existsByDeviceIdAndUnlinkedAtIsNullAndInventoryIdNot(deviceId, id)) {
                throw new IllegalArgumentException("That enrolled device is already linked to another tablet.");
            }
        }
        if (current != null) {
            current.setUnlinkedAt(now);
            current.setUnlinkedByUserId(actorId);
            enrolments.save(current);
            record(id, TabletInventoryEventType.UNLINKED, actorId, now, current.getId(), current.getDeviceId(),
                    event -> { });
        }
        Long openedId = null;
        if (deviceId != null) {
            MobileInventoryEnrolment opened = new MobileInventoryEnrolment();
            opened.setInventoryId(id);
            opened.setDeviceId(deviceId);
            opened.setLinkedAt(now);
            opened.setLinkedByUserId(actorId);
            opened = enrolments.save(opened);
            openedId = opened.getId();
            record(id, TabletInventoryEventType.LINKED, actorId, now, openedId, deviceId, event -> { });
        }
        item.setUpdatedAt(now);
        item.setRowVersion(item.getRowVersion() + 1);
        items.save(item);
    }

    @Transactional(readOnly = true)
    public List<SelectOptionDto> unitOptions(String q) {
        String term = q == null ? "" : q.trim();
        Pageable limit = PageRequest.of(0, OPTION_LIMIT);
        Page<OperationalUnit> page;
        if (!SecurityUtils.isUnitScopedOnly()) {
            page = term.isEmpty()
                    ? units.findAll(limit)
                    : units.search(term, limit);
        } else {
            Set<Long> visible = scope.getAccessibleUnitIds(SecurityUtils.currentUserId());
            if (visible.isEmpty()) {
                return List.of();
            }
            page = term.isEmpty()
                    ? units.findByIdIn(visible, limit)
                    : units.searchInIds(term, visible, limit);
        }
        return page.getContent().stream()
                .map(unit -> SelectOptionDto.of(String.valueOf(unit.getId()), unitLabel(unit)))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SelectOptionDto> userOptions(String q) {
        String term = q == null || q.isBlank() ? "" : q.trim();
        Page<User> page = term.isEmpty()
                ? users.findAll(PageRequest.of(0, OPTION_LIMIT))
                : users.search(term, PageRequest.of(0, OPTION_LIMIT));
        return page.getContent().stream()
                .filter(User::isActive)
                .map(user -> SelectOptionDto.of(String.valueOf(user.getId()), personLabel(user)))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SelectOptionDto> deviceOptions(String q, long inventoryId, Long currentDeviceId) {
        if (!appSettings.isDeviceEnrollmentEnabled()) {
            return List.of();
        }
        String term = q == null ? "" : q.trim();
        long keepId = currentDeviceId == null ? -1L : currentDeviceId;
        return devices.findLinkable(DeviceStatus.APPROVED, term, inventoryId, keepId,
                        PageRequest.of(0, OPTION_LIMIT))
                .stream()
                .map(device -> SelectOptionDto.of(String.valueOf(device.getId()), deviceOptionLabel(device)))
                .toList();
    }

    private MobileInventoryItem locked(long id) {
        return items.findLocked(id).orElseThrow(() -> new IllegalArgumentException("Tablet not found."));
    }

    private void requireVisible(MobileInventoryItem item) {
        if (!SecurityUtils.isUnitScopedOnly()) {
            return;
        }
        Long unitId = item.getOperationalUnitId();
        if (unitId == null || !scope.canAccessUnit(SecurityUtils.currentUserId(), unitId)) {
            throw new IllegalArgumentException("Tablet not found.");
        }
    }

    private void requireAssignable(Long unitId) {
        if (unitId == null) {
            if (SecurityUtils.isUnitScopedOnly()) {
                throw new IllegalArgumentException("You cannot leave a tablet outside a unit you can see.");
            }
            return;
        }
        if (!units.existsById(unitId)) {
            throw new IllegalArgumentException("Operational unit not found.");
        }
        if (SecurityUtils.isUnitScopedOnly()
                && !scope.canAccessUnit(SecurityUtils.currentUserId(), unitId)) {
            throw new IllegalArgumentException("You cannot assign this tablet to that unit.");
        }
    }

    private void requireCustodian(Long userId) {
        if (userId == null) {
            return;
        }
        User user = users.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Custodian not found."));
        if (!user.isActive()) {
            throw new IllegalArgumentException("Custodian is not an active user.");
        }
    }

    private void requireUnique(Normalized spec, long id) {
        if (items.tagTaken(spec.tag(), id)) {
            throw new IllegalArgumentException("Duplicate tablet tag: " + spec.tag());
        }
        if (spec.serial() != null && items.serialTaken(spec.serial(), id)) {
            throw new IllegalArgumentException("Duplicate tablet serial: " + spec.serial());
        }
        if (spec.imei1() != null && items.imeiTaken(spec.imei1(), id)) {
            throw new IllegalArgumentException("Duplicate IMEI: " + spec.imei1());
        }
        if (spec.imei2() != null && items.imeiTaken(spec.imei2(), id)) {
            throw new IllegalArgumentException("Duplicate IMEI: " + spec.imei2());
        }
    }

    private void requireVersion(MobileInventoryItem item, Long expected) {
        if (expected == null || expected != item.getRowVersion()) {
            throw new IllegalStateException("This tablet was changed by someone else. Reload and try again.");
        }
    }

    private static void apply(MobileInventoryItem item, Normalized spec) {
        item.setTag(spec.tag());
        item.setDisplayName(spec.name());
        item.setDeviceClass(spec.deviceClass());
        item.setManufacturer(spec.manufacturer());
        item.setModel(spec.model());
        item.setSerialNumber(spec.serial());
        item.setHasSim(spec.hasSim());
        item.setSimSerial(spec.simSerial());
        item.setImei1(spec.imei1());
        item.setImei2(spec.imei2());
        item.setInstallationChannel(spec.channel());
        item.setInstalledVersion(spec.version());
        item.setOperationalUnitId(spec.unitId());
        item.setCustodianUserId(spec.custodianId());
        item.setLifecycle(spec.lifecycle());
        item.setNotes(spec.notes());
    }

    private static boolean specsDiffer(MobileInventoryItem item, Normalized spec) {
        return !item.getTag().equals(spec.tag())
                || !Objects.equals(item.getDisplayName(), spec.name())
                || item.getDeviceClass() != spec.deviceClass()
                || !Objects.equals(item.getManufacturer(), spec.manufacturer())
                || !Objects.equals(item.getModel(), spec.model())
                || !Objects.equals(item.getSerialNumber(), spec.serial())
                || item.isHasSim() != spec.hasSim()
                || !Objects.equals(item.getSimSerial(), spec.simSerial())
                || !Objects.equals(item.getImei1(), spec.imei1())
                || !Objects.equals(item.getImei2(), spec.imei2())
                || item.getInstallationChannel() != spec.channel()
                || !Objects.equals(item.getInstalledVersion(), spec.version())
                || !Objects.equals(blankToNull(item.getNotes()), spec.notes());
    }

    private Normalized normalize(TabletInventoryForm form, boolean creating) {
        if (form == null) {
            throw new IllegalArgumentException("Tablet tag is required.");
        }
        String tag = creating ? normalizeTag(form.getTag()) : null;
        if (creating && tag == null) {
            throw new IllegalArgumentException("Tablet tag is required.");
        }
        TabletClass deviceClass = enumValue(TabletClass.class, form.getDeviceClass(), "Tablet type is required.");
        TabletLifecycle lifecycle = enumValue(TabletLifecycle.class, form.getLifecycle(), "Tablet lifecycle is required.");
        TabletChannel channel = blankToNull(form.getChannel()) == null
                ? null
                : enumValue(TabletChannel.class, form.getChannel(), "Tablet installation channel is not recognised.");
        String version = blankToNull(form.getInstalledVersion());
        if (channel == TabletChannel.APK) {
            if (version == null) {
                throw new IllegalArgumentException("An APK version is required when the tablet uses the APK.");
            }
            if (version.length() > 64) {
                throw new IllegalArgumentException("APK version is too long.");
            }
        } else {
            version = null;
        }
        boolean hasSim = form.isHasSim();
        String sim = hasSim ? digits(form.getSimSerial()) : null;
        String imei1 = hasSim ? digits(form.getImei1()) : null;
        String imei2 = hasSim ? digits(form.getImei2()) : null;
        if (hasSim) {
            if (sim == null || sim.length() < 18 || sim.length() > 22) {
                throw new IllegalArgumentException("A SIM serial is required when the tablet has a SIM.");
            }
            if (imei1 == null || imei1.length() != 15) {
                throw new IllegalArgumentException("IMEI must be 15 digits.");
            }
            if (imei2 != null && imei2.length() != 15) {
                throw new IllegalArgumentException("IMEI must be 15 digits.");
            }
            if (imei2 != null && imei2.equals(imei1)) {
                throw new IllegalArgumentException("The two IMEIs must be different.");
            }
        }
        Long unitId = form.getOperationalUnitId();
        if (lifecycle == TabletLifecycle.IN_SERVICE && unitId == null) {
            throw new IllegalArgumentException("A tablet in service must be assigned to an operational unit.");
        }
        String notes = blankToNull(form.getNotes());
        if (notes != null && notes.length() > 500) {
            throw new IllegalArgumentException("Tablet notes are too long.");
        }
        return new Normalized(
                tag,
                bounded(form.getDisplayName(), 120),
                deviceClass,
                bounded(form.getManufacturer(), 80),
                bounded(form.getModel(), 80),
                bounded(form.getSerialNumber(), 80),
                hasSim,
                sim,
                imei1,
                imei2,
                channel,
                version,
                unitId,
                form.getCustodianUserId(),
                lifecycle,
                notes);
    }

    private String unitName(Long unitId) {
        if (unitId == null) {
            return null;
        }
        return units.findById(unitId).map(TabletInventoryService::unitLabel).orElse(null);
    }

    private void record(long inventoryId, TabletInventoryEventType type, long actorId, long now,
                        Long enrolmentId, Long deviceId, java.util.function.Consumer<MobileInventoryEvent> fill) {
        MobileInventoryEvent event = new MobileInventoryEvent();
        event.setInventoryId(inventoryId);
        event.setEventType(type);
        event.setOccurredAt(now);
        event.setActorUserId(actorId);
        event.setEnrolmentId(enrolmentId);
        event.setDeviceId(deviceId);
        fill.accept(event);
        events.save(event);
    }

    static String normalizeTag(String raw) {
        String tag = blankToNull(raw);
        if (tag == null) {
            return null;
        }
        tag = tag.replaceAll("\\s+", " ");
        if (tag.length() > 64) {
            throw new IllegalArgumentException("Tablet tag is too long.");
        }
        return tag;
    }

    /** Persian and Arabic-Indic digits become ASCII, and separators are dropped. */
    static String digits(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length(); ) {
            int c = raw.codePointAt(i);
            i += Character.charCount(c);
            if (c >= '0' && c <= '9') {
                out.append((char) c);
            } else if (c >= '۰' && c <= '۹') {
                out.append((char) ('0' + (c - '۰')));
            } else if (c >= '٠' && c <= '٩') {
                out.append((char) ('0' + (c - '٠')));
            } else if (c == ' ' || c == '-' || c == '\u200c') {
                // dropped
            } else {
                throw new IllegalArgumentException("IMEI and SIM serial must be digits.");
            }
        }
        return out.isEmpty() ? null : out.toString();
    }

    private static String bounded(String raw, int max) {
        String value = blankToNull(raw);
        if (value != null && value.length() > max) {
            throw new IllegalArgumentException("A tablet field is too long.");
        }
        return value;
    }

    private static String blankToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String raw, String message) {
        String value = blankToNull(raw);
        if (value == null) {
            throw new IllegalArgumentException(message);
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(message);
        }
    }

    public static String unitLabel(OperationalUnit unit) {
        if (unit.getName() != null && !unit.getName().isBlank()) {
            return unit.getName();
        }
        return unit.getCode();
    }

    public static String personLabel(User user) {
        if (user.getFullName() != null && !user.getFullName().isBlank()) {
            return user.getFullName();
        }
        return user.getUsername();
    }

    private static String deviceOptionLabel(Device device) {
        String name = device.getLabel() == null || device.getLabel().isBlank() ? "بدون نام" : device.getLabel();
        return device.getId() + " · " + name;
    }

    private record Normalized(
            String tag,
            String name,
            TabletClass deviceClass,
            String manufacturer,
            String model,
            String serial,
            boolean hasSim,
            String simSerial,
            String imei1,
            String imei2,
            TabletChannel channel,
            String version,
            Long unitId,
            Long custodianId,
            TabletLifecycle lifecycle,
            String notes) {}
}
