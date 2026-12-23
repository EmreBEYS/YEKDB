package com.yekdb.query.command;

/** A null literal means DROP DEFAULT. SQL NULL is the text "NULL". */
public record ColumnChange(String column, String type, String literal) implements AlterTableAction {}
