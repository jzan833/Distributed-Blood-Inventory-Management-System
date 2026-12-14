package com.redhope.service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class HospitalPhoto {
    private HospitalPhoto() {}

    static byte[] decode(String encoded) {
        if (encoded == null || encoded.isBlank()) return null;
        if (encoded.length() > 900000) throw new IllegalArgumentException("Photo is too large.");
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))) {
            var readers = ImageIO.getImageReadersByFormatName("JPEG");
            var reader = readers.next();
            try {
                reader.setInput(input);
                if (reader.getWidth(0) > 1600 || reader.getHeight(0) > 1600)
                    throw new IllegalArgumentException("Photo dimensions exceed 1600 pixels.");
                BufferedImage image = reader.read(0);
                var bytes = new ByteArrayOutputStream();
                if (!ImageIO.write(image, "jpg", bytes)) throw new IOException();
                return bytes.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Please select a valid hospital photograph.");
        }
    }
}
