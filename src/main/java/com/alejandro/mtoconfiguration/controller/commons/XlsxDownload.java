package com.alejandro.mtoconfiguration.controller.commons;

import com.alejandro.mtoconfiguration.core.excel.ImportTemplateWriter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Un libro {@code .xlsx} servido como descarga, con el nombre con el que se guarda. */
public final class XlsxDownload {

    private XlsxDownload() {
    }

    public static ResponseEntity<byte[]> of(byte[] workbook, String fileName) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(ImportTemplateWriter.XLSX_CONTENT_TYPE))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"%s\"".formatted(fileName))
                .body(workbook);
    }
}
