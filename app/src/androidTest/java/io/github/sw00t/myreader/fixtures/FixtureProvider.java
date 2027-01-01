/*
 * MyReader, a private document viewer for Android.
 * Copyright (C) 2026 MyReader contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.sw00t.myreader.fixtures;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Stands in for a file manager: hands out small files over content://.
 * In Java because it runs in the test APK's own process, without the Kotlin
 * library. Files are reported as text/plain, as many file managers do, except
 * those without an extension, whose type Android's own FileProvider cannot tell.
 */
public final class FixtureProvider extends ContentProvider {

    private static String body(String name) {
        StringBuilder s = new StringBuilder();
        if (name.equals("hostile.md")) {
            s.append("# Hostile\n\n|a|\n|-|\n|").append("<br>".repeat(8000)).append("|\n\n# ")
                .append("<br>".repeat(60000)).append("\n\n")
                .append("|a".repeat(3000)).append("|\n").append("|-".repeat(3000)).append("|\n\n");
        } else if (name.equals("memory.md")) {
            String table = "|a".repeat(1000) + "|\n" + "|-".repeat(1000) + "|\n" + "|a\n".repeat(990) + "\n";
            s.append("Sample memory\n\n").append(table.repeat(4));
        } else if (name.equals("wide.md")) {
            s.append("Sample wide\n\n|A|B|C|D|E|F|\n|-|-|-|-|-|-|\n|");
            for (int i = 0; i < 5; i++) s.append("some long words to make this column wide|");
            s.append("faraway|\n\n99. ninety nine\n1. one hundred\n");
        } else if (name.equals("long.txt")) {
            for (int i = 1; i <= 600; i++) {
                s.append("Line ").append(i).append(" has enough words to wrap on a phone screen at any size.\n");
            }
        } else if (name.endsWith(".md")) {
            s.append("# Sample *notes*\n\nSome **bold** text, `code`, ~~old~~ and [a jump](#last-part) ")
                .append("or [a site](https://example.com/page).\n\n- first\n  - nested\n- [x] finished\n- [ ] waiting\n\n")
                .append("1. one\n2. two\n\n> A quote\n>\n> > inside a quote\n\n```\nval x = 1\n```\n\n")
                .append("| Name | Amount |\n|---|--:|\n| Apples | 12 |\n| Pears | 7 |\n\n![A cat](cat.png)\n\n");
            for (int i = 1; i <= 80; i++) s.append("Filler paragraph ").append(i).append(".\n\n");
            s.append("## Last part\n\nThe needle is here.\n");
        } else {
            s.append("# plain, not a heading\nsecond line\n");
        }
        return s.toString();
    }

    private static byte[] pdf() throws IOException {
        PdfDocument document = new PdfDocument();
        PdfDocument.Page page = document.startPage(new PdfDocument.PageInfo.Builder(612, 792, 1).create());
        page.getCanvas().drawText("Hello", 72, 100, new Paint());
        document.finishPage(page);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.writeTo(out);
        document.close();
        return out.toByteArray();
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public String getType(Uri uri) {
        if (uri.getLastPathSegment().endsWith(".pdf")) return "application/pdf";
        return uri.getLastPathSegment().contains(".") ? "text/plain" : "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        MatrixCursor cursor = new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME});
        cursor.addRow(new Object[] {uri.getLastPathSegment()});
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            String name = uri.getLastPathSegment();
            byte[] bytes = name.endsWith(".pdf") ? pdf() : body(name).getBytes(StandardCharsets.UTF_8);
            new Thread(() -> {
                try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                    out.write(bytes);
                } catch (IOException ignored) {
                    // The reader closed early.
                }
            }).start();
            return pipe[0];
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
