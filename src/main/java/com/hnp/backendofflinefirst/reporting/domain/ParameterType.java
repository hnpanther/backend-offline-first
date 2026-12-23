package com.hnp.backendofflinefirst.reporting.domain;

/**
 * The closed list of filters a report may ask its reader for. Each binds one value of one SQL type;
 * nothing a reader types ever becomes part of the statement.
 */
public enum ParameterType {
    DATE_FROM("تاریخ — از ابتدای روز", "timestamptz"),
    DATE_TO("تاریخ — تا پایان روز", "timestamptz"),
    TEXT("متن", "text"),
    NUMBER("عدد", "numeric"),
    BOOLEAN("بله یا خیر", "boolean"),
    UNIT("واحد عملیاتی", "bigint"),
    ASSET("تجهیز", "bigint"),
    ASSET_CLASS("کلاس تجهیز", "bigint"),
    PERSON("کاربر", "bigint"),
    TEMPLATE("قالب لاگ‌شیت", "bigint"),
    FORM("فرم", "bigint"),
    CHOICE("انتخاب از فهرست", "text");

    private final String labelFa;
    private final String sqlType;

    ParameterType(String labelFa, String sqlType) {
        this.labelFa = labelFa;
        this.sqlType = sqlType;
    }

    public String labelFa() {
        return labelFa;
    }

    public String sqlType() {
        return sqlType;
    }

    /** Whether the reader picks it from rows of the database, by id. */
    public boolean picked() {
        return this == UNIT || this == ASSET || this == ASSET_CLASS || this == PERSON || this == TEMPLATE || this == FORM;
    }
}
