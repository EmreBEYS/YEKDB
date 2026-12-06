package com.yekdb.index.persistence;

/**
 * Diskteki kalici indeks yapisinin butunluk sonucudur.
 */
public record IndexIntegrityReport(
        long generation,
        int pageCount,
        int indexCount,
        long keyCount,
        long pointerCount
) {
}
