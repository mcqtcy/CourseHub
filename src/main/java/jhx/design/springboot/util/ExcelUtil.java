package jhx.design.springboot.util;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class ExcelUtil {

    public static byte[] export(String sheetName, String[] headers, List<String[]> rows) throws Exception {
        try (Workbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(sheetName);
            Row head = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                head.createCell(i).setCellValue(headers[i]);
            }
            int index = 1;
            for (String[] data : rows) {
                Row row = sheet.createRow(index++);
                for (int i = 0; i < data.length; i++) {
                    row.createCell(i).setCellValue(data[i] == null ? "" : data[i]);
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    public static List<String[]> readRows(InputStream in) throws Exception {
        List<String[]> list = new ArrayList<>();
        DataFormatter formatter = new DataFormatter();
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            Row head = sheet.getRow(0);
            int cols = head == null ? 0 : head.getLastCellNum();
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) {
                    continue;
                }
                String[] data = new String[cols];
                boolean empty = true;
                for (int j = 0; j < cols; j++) {
                    data[j] = getValue(formatter, row.getCell(j));
                    if (!data[j].isEmpty()) {
                        empty = false;
                    }
                }
                if (!empty) {
                    list.add(data);
                }
            }
        }
        return list;
    }

    public static void write(HttpServletResponse response, byte[] data, String fileName) throws Exception {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment;filename=" + fileName);
        OutputStream out = response.getOutputStream();
        out.write(data);
        out.flush();
    }

    public static Integer toInt(String s) {
        try {
            return Integer.valueOf(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    public static Double toDouble(String s) {
        try {
            return Double.valueOf(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static String getValue(DataFormatter formatter, Cell cell) {
        if (cell == null) {
            return "";
        }
        return formatter.formatCellValue(cell).trim();
    }
}
