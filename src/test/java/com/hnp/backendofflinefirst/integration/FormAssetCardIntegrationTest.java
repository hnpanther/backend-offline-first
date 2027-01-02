package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.FormScenario;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The card under a form's equipment field (V92): what it shows, to whom, and what it never gives away. */
@Transactional
class FormAssetCardIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String CARD = "GET:/api/forms/{id}/fields/{key}/assets/{assetId}/card";

    @Autowired WebApplicationContext context;
    @Autowired BeanFactory beans;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;

    MockMvc mvc;
    FormScenario plant;
    AssetEntry mine;
    AssetEntry theirs;
    FormDefinition form;
    Authentication filer;

    @BeforeEach
    void plant() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        plant = new FormScenario(beans);
        mine = plant.mine;
        theirs = plant.theirs;
        form = plant.form("اعلام خرابی");
        field("both", true, true, true);
        field("state", true, true, false);
        field("history", true, false, true);
        field("nothing", true, false, false);
        field("scoped", false, true, true);
        plant.openAlarm(mine, plant.ours);
        plant.openAlarm(theirs, plant.others);
        jdbc.update("UPDATE asset_entries SET criticality = 'CRITICAL', status = 'در سرویس' WHERE id IN (?, ?)", mine.getId(), theirs.getId());
        // The operator's real permissions, which the migration has to have given the new ones to.
        filer = plant.plant.signIn(plant.filer, "OPERATOR");
        em.flush();
        em.clear();
    }

    @Test
    @DisplayName("equipment of the filer's own unit shows its state whole, and its history when the field asks for it")
    void ownEquipment() throws Exception {
        card("both", mine).andExpect(status().isOk()).andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.showsState").value(true)).andExpect(jsonPath("$.showsHistory").value(true))
                .andExpect(jsonPath("$.elsewhere").value(false)).andExpect(jsonPath("$.card.alarmLevel").value("DANGER"))
                .andExpect(jsonPath("$.card.alarms[0].lastValue").value("7.2")).andExpect(jsonPath("$.card.criticality").value("CRITICAL"))
                .andExpect(jsonPath("$.card.recentRounds").isArray()).andExpect(jsonPath("$.parameters").isArray());
        card("state", mine).andExpect(jsonPath("$.card.alarmLevel").value("DANGER")).andExpect(jsonPath("$.showsHistory").value(false))
                .andExpect(jsonPath("$.card.recentRounds").doesNotExist());
        card("history", mine).andExpect(jsonPath("$.showsState").value(false)).andExpect(jsonPath("$.card.alarmLevel").doesNotExist())
                .andExpect(jsonPath("$.card.alarms").doesNotExist()).andExpect(jsonPath("$.card.criticality").doesNotExist())
                .andExpect(jsonPath("$.card.recentRounds").isArray());
        older("both", mine).andExpect(status().isOk()).andExpect(jsonPath("$.rounds").isArray());
    }

    @Test
    @DisplayName("another unit's equipment, found by the plant-wide search, gives the parameter and the severity and nothing else")
    void equipmentElsewhere() throws Exception {
        card("both", theirs).andExpect(status().isOk()).andExpect(jsonPath("$.elsewhere").value(true))
                .andExpect(jsonPath("$.showsHistory").value(false)).andExpect(jsonPath("$.card.alarms[0].fieldLabel").value("لرزش"))
                .andExpect(jsonPath("$.card.alarms[0].severity").value("DANGER")).andExpect(jsonPath("$.card.alarms[0].restricted").value(true))
                .andExpect(jsonPath("$.card.alarms[0].lastValue").doesNotExist()).andExpect(jsonPath("$.card.alarms[0].alarmId").doesNotExist())
                .andExpect(jsonPath("$.card.criticality").doesNotExist()).andExpect(jsonPath("$.card.operationalStatus").doesNotExist())
                .andExpect(jsonPath("$.card.condition").doesNotExist()).andExpect(jsonPath("$.card.recentRounds").doesNotExist())
                .andExpect(jsonPath("$.card.recentFilings").doesNotExist()).andExpect(jsonPath("$.parameters").doesNotExist());
        older("both", theirs).andExpect(status().isForbidden());
        panel("both", theirs).andExpect(content().string(containsString("data-asset-elsewhere"))).andExpect(content().string(containsString("لرزش")))
                .andExpect(content().string(not(containsString("7.2"))));
    }

    @Test
    @DisplayName("refused: a field without the settings, equipment outside its coverage, a form that is not theirs, no permission")
    void refusals() throws Exception {
        card("nothing", mine).andExpect(status().isForbidden());
        card("unknown", mine).andExpect(status().isForbidden());
        card("scoped", mine).andExpect(status().isOk());
        card("scoped", theirs).andExpect(status().isForbidden());
        older("state", mine).andExpect(status().isForbidden());
        panel("nothing", mine).andExpect(status().isOk()).andExpect(content().string(not(containsString("data-asset-card"))));
        FormDefinition foreign = plant.form("فرم دیگر", plant.others);
        plant.field(foreign, "both", "تجهیز", "asset", settings(true, true, true));
        em.flush();
        mvc.perform(get("/api/forms/{id}/fields/both/assets/{a}/card", foreign.getId(), mine.getId()).with(authentication(filer))).andExpect(status().isForbidden());
        mvc.perform(get("/api/forms/{id}/fields/both/assets/999999999/card", form.getId()).with(authentication(filer))).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("reading the form does not by itself allow the card")
    void thePermissionIsItsOwn() throws Exception {
        jdbc.update("DELETE FROM role_permissions WHERE permission_id IN (SELECT id FROM permissions WHERE code LIKE ?)", CARD.replace("card", "%"));
        filer = plant.plant.signIn(plant.filer, "OPERATOR");
        card("both", mine).andExpect(status().isForbidden());
        older("both", mine).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("with the tablet's history switched off the alarms stay and the past goes; the panel is not affected")
    void theTabletSwitch() throws Exception {
        jdbc.update("INSERT INTO app_settings (setting_key, value, updated_at) VALUES ('tablet.asset_history_enabled', 'false', 1) "
                + "ON CONFLICT (setting_key) DO UPDATE SET value = 'false'");
        em.clear();
        card("both", mine).andExpect(jsonPath("$.showsHistory").value(false)).andExpect(jsonPath("$.card.alarmLevel").value("DANGER"))
                .andExpect(jsonPath("$.card.recentRounds").doesNotExist());
        older("both", mine).andExpect(status().isForbidden());
        panel("both", mine).andExpect(content().string(containsString("7.2"))).andExpect(content().string(containsString("سابقهٔ پذیرفته‌شده‌ای")));
    }

    @Test
    @DisplayName("the page that fills the form opens, and names the card's address only for a field that shows one")
    void theFillPage() throws Exception {
        String page = mvc.perform(get("/form-submissions/new").param("formId", "" + form.getId()).with(authentication(filer)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        for (String key : java.util.List.of("both", "state", "history", "scoped")) {
            assertThat(page).contains("data-asset-card-url=\"/forms/" + form.getId() + "/asset-card?fieldKey=" + key + "\"");
        }
        assertThat(page).contains("/assets?fieldKey=nothing").doesNotContain("asset-card?fieldKey=nothing");
    }

    private ResultActions card(String key, AssetEntry asset) throws Exception {
        return mvc.perform(get("/api/forms/{id}/fields/{key}/assets/{a}/card", form.getId(), key, asset.getId()).with(authentication(filer)));
    }

    private ResultActions older(String key, AssetEntry asset) throws Exception {
        return mvc.perform(get("/api/forms/{id}/fields/{key}/assets/{a}/history", form.getId(), key, asset.getId()).param("source", "all").with(authentication(filer)));
    }

    private ResultActions panel(String key, AssetEntry asset) throws Exception {
        return mvc.perform(get("/forms/{id}/asset-card", form.getId()).param("fieldKey", key).param("assetId", "" + asset.getId()).with(authentication(filer)));
    }

    private void field(String key, boolean plantWide, boolean state, boolean history) {
        plant.field(form, key, "تجهیز " + key, "asset", settings(plantWide, state, history));
    }

    private static Map<String, Object> settings(boolean plantWide, boolean state, boolean history) {
        Map<String, Object> validation = new java.util.LinkedHashMap<>(Map.of("capture", "ONLINE", "assetCoverage", "HIERARCHY"));
        FieldCaptureSupport.applyOnlineSearchScope(validation, "asset", "on", plantWide);
        return FieldCaptureSupport.applyAssetCard(validation, "asset", state, history);
    }
}
