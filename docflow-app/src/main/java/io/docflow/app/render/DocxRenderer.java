package io.docflow.app.render;

import io.docflow.core.render.RecordRenderer;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

@Component
public class DocxRenderer implements RecordRenderer {

    @Override
    public String format() { return "docx"; }

    @Override
    public String contentType() {
        return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    }

    @Override
    public String fileExtension() { return "docx"; }

    @Override
    public byte[] render(List<Map<String, Object>> records) throws RenderException {
        try (XWPFDocument doc = new XWPFDocument()) {
            // Title
            XWPFParagraph title = doc.createParagraph();
            title.setAlignment(ParagraphAlignment.CENTER);
            XWPFRun titleRun = title.createRun();
            titleRun.setText("Exported Records");
            titleRun.setBold(true);
            titleRun.setFontSize(16);

            int index = 1;
            for (Map<String, Object> record : records) {
                // Record heading
                XWPFParagraph heading = doc.createParagraph();
                XWPFRun headingRun = heading.createRun();
                headingRun.setText("Record " + index++);
                headingRun.setBold(true);
                headingRun.setFontSize(12);

                // Sort keys for consistent output
                List<String> keys = new ArrayList<>(new TreeSet<>(record.keySet()));
                for (String key : keys) {
                    Object val = record.get(key);
                    XWPFParagraph fieldPara = doc.createParagraph();
                    XWPFRun fieldRun = fieldPara.createRun();
                    fieldRun.setText(key + ": " + (val == null ? "" : val.toString()));
                }

                // Separator paragraph
                doc.createParagraph();
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.write(baos);
            return baos.toByteArray();
        } catch (IOException e) {
            throw new RenderException("Failed to render DOCX document", e);
        }
    }
}
