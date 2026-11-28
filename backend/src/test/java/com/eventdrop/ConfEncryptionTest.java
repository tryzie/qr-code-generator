package com.eventdrop;

import com.eventdrop.config.AESUtils;
import com.eventdrop.config.ConfXMLHandler;
import com.eventdrop.services.MediaProcessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfEncryptionTest {

    @Test
    void cleartextValuesAreEncryptedOnceAndDecryptOnRead(@TempDir Path dir) throws Exception {
        AESUtils.init(dir.resolve("keys"));
        Path conf = dir.resolve("conf.xml");
        Files.writeString(conf, """
                <API><DB>
                  <HOST>localhost</HOST>
                  <USERNAME TYPE="CLEARTEXT">postgres</USERNAME>
                  <PASSWORD TYPE="CLEARTEXT">s3cret</PASSWORD>
                  <EMPTY TYPE="CLEARTEXT"></EMPTY>
                </DB></API>""");

        Document doc = ConfXMLHandler.processAndEncrypt(conf.toString());
        String written = Files.readString(conf);
        assertFalse(written.contains("s3cret"), "password must not stay on disk in cleartext");
        assertTrue(written.contains("<PASSWORD TYPE=\"ENCRYPTED\">"));
        assertTrue(written.contains("<EMPTY TYPE=\"CLEARTEXT\""), "empty values stay CLEARTEXT so they can be filled in later");
        assertEquals("s3cret", ConfXMLHandler.readValue(doc, "//DB/PASSWORD"));
        assertEquals("localhost", ConfXMLHandler.readValue(doc, "//DB/HOST"));

        // second run: nothing re-encrypted, same ciphertext, still readable
        Document again = ConfXMLHandler.processAndEncrypt(conf.toString());
        assertEquals(written, Files.readString(conf));
        assertEquals("postgres", ConfXMLHandler.readValue(again, "//DB/USERNAME"));

        // a restart re-loads the same RSA-wrapped AES key
        AESUtils.init(dir.resolve("keys"));
        assertEquals("s3cret", ConfXMLHandler.readValue(ConfXMLHandler.processAndEncrypt(conf.toString()), "//DB/PASSWORD"));
    }

    @Test
    void sniffsRealFileTypeNotExtension(@TempDir Path dir) throws Exception {
        Path png = dir.resolve("photo.jpg");
        Files.write(png, new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13, 'I', 'H', 'D', 'R'});
        assertEquals("image/png", MediaProcessor.sniff(png).mime());

        Path mov = dir.resolve("clip.bin");
        Files.write(mov, new byte[]{0, 0, 0, 20, 'f', 't', 'y', 'p', 'q', 't', ' ', ' ', 0, 0, 0, 0});
        assertEquals("video/quicktime", MediaProcessor.sniff(mov).mime());

        Path heic = dir.resolve("IMG_0001.HEIC");
        Files.write(heic, new byte[]{0, 0, 0, 24, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c', 0, 0, 0, 0});
        assertEquals("image/heic", MediaProcessor.sniff(heic).mime());

        Path txt = dir.resolve("fake.jpg");
        Files.writeString(txt, "definitely not an image");
        assertNull(MediaProcessor.sniff(txt));
    }
}
