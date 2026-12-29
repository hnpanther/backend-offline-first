package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.service.OperationalUnitScopeService;
import com.hnp.backendofflinefirst.service.OperationalUnitService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** «سرپرستان اصلی» of a unit (V84): several, chosen beside the supervisors, and posted by the page. */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {"GET:/operational-units", "POST:/operational-units",
        "POST:/operational-units/{id}", Capabilities.SCOPE_PLANT_WIDE})
class UnitMainSupervisorsIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UserRepository userRepository;
    @Autowired OperationalUnitService unitService;
    @Autowired OperationalUnitScopeService scopeService;

    private MockMvc mvc;
    private Long unitId;
    private String code;
    private String a;
    private String b;
    private String c;

    @BeforeEach
    void seed() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        long now = System.currentTimeMillis();
        code = "MAIN-" + System.nanoTime();
        OperationalUnit unit = new OperationalUnit();
        unit.setCode(code);
        unit.setName("واحد سرپرستان");
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        unitId = unitRepository.saveAndFlush(unit).getId();
        a = user("a");
        b = user("b");
        c = user("c");
    }

    @Test
    void severalMainSupervisorsAreSavedAndAreSupervisorsToo() throws Exception {
        save(List.of(a, b), List.of(b, c), true);
        assertThat(ids(unitService.primarySupervisorIds(unitId))).containsExactlyInAnyOrder(a, b);
        assertThat(ids(unitService.getSupervisorIds(unitId))).containsExactlyInAnyOrder(a, b, c);
        assertThat(scopeService.getSupervisedUnitIds(Long.valueOf(a))).contains(unitId);

        String page = mvc.perform(get("/operational-units").param("q", code).param("editId", String.valueOf(unitId)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        // Two lists that share nobody, and the marks in the table.
        assertThat(page).contains("data-name=\"supervisorIds\" data-selected=\"" + c + "\"");
        assertThat(page).containsPattern("data-name=\"primarySupervisorIds\" data-selected=\"(" + a + "," + b + "|" + b + "," + a + ")\"");
        assertThat(page.split("data-primary-supervisor=\"true\"", -1)).hasSize(3);
    }

    @Test
    void anEmptiedListClearsTheMarksAndAPageThatNeverHadItKeepsThem() throws Exception {
        save(List.of(a), List.of(b), true);
        // A page opened before V84: every supervisor in one list, and no marker.
        save(List.of(), List.of(a, b), false);
        assertThat(ids(unitService.primarySupervisorIds(unitId))).containsExactly(a);
        save(List.of(), List.of(a, b), true);
        assertThat(unitService.primarySupervisorIds(unitId)).isEmpty();
        assertThat(ids(unitService.getSupervisorIds(unitId))).containsExactlyInAnyOrder(a, b);
    }

    @Test
    void aNewUnitTakesItsMainSupervisorsAtOnce() throws Exception {
        mvc.perform(post("/operational-units").with(csrf()).param("code", code + "-N").param("name", "تازه")
                        .param("primarySupervisorIds", a, b).param("supervisorIds", c))
                .andExpect(flash().attributeExists("successMessage"));
        Long created = unitRepository.findByCodeIgnoreCase(code + "-N").orElseThrow().getId();
        assertThat(ids(unitService.primarySupervisorIds(created))).containsExactlyInAnyOrder(a, b);
        assertThat(ids(unitService.getSupervisorIds(created))).containsExactlyInAnyOrder(a, b, c);
    }

    private void save(List<String> main, List<String> supervisors, boolean shown) throws Exception {
        var request = post("/operational-units/" + unitId).with(csrf()).param("code", code).param("name", "واحد سرپرستان");
        if (!main.isEmpty()) {
            request.param("primarySupervisorIds", main.toArray(String[]::new));
        }
        request.param("supervisorIds", supervisors.toArray(String[]::new));
        if (shown) {
            request.param("primarySupervisorsShown", "true");
        }
        mvc.perform(request).andExpect(flash().attributeExists("successMessage"));
    }

    private static List<String> ids(List<Long> ids) {
        return ids.stream().map(String::valueOf).toList();
    }

    private String user(String name) {
        long now = System.currentTimeMillis();
        User user = new User();
        user.setUsername("main-" + name + "-" + code);
        user.setPersonnelCode("PC-" + name + "-" + code);
        user.setPasswordHash("not-used");
        user.setActive(true);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        return String.valueOf(userRepository.saveAndFlush(user).getId());
    }
}
