/*

Copyright (c) 2017-2026 Hiroaki Tateshita

Permission is hereby granted, free of charge, to any person obtaining a copy 
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell 
copies of the Software, and to permit persons to whom the Software is furnished
to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all 
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, 
INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A 
PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT 
HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION 
OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE 
SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

this source code includes the work that is distributed in the Apache License 2.0
http://www.apache.org/licenses/LICENSE-2.0

 */

package org.braincopy.jspwiki.plugin;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

import org.apache.commons.imaging.Imaging;
import org.apache.commons.imaging.common.ImageMetadata;
import org.apache.commons.imaging.formats.jpeg.JpegImageMetadata;
import org.apache.commons.imaging.formats.jpeg.exif.ExifRewriter;
import org.apache.commons.imaging.formats.jpeg.xmp.JpegXmpRewriter;
import org.apache.commons.imaging.formats.tiff.TiffImageMetadata;
import org.apache.commons.imaging.formats.tiff.constants.TiffTagConstants;

/**
 * An uploaded picture and what its EXIF says about it.
 */
class Photo {

	private final byte[] data;
	private final boolean jpeg;
	private Double lat;
	private Double lon;
	private int orientation = TiffTagConstants.ORIENTATION_VALUE_HORIZONTAL_NORMAL;
	private boolean exif = false;

	/**
	 * @param data     content of the file
	 * @param filename name of the file
	 * @throws IOException if the file is a JPEG file with a broken structure
	 */
	Photo(final byte[] data, final String filename) throws IOException {
		this.data = data;
		this.jpeg = data.length > 2 && (data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xd8;
		if (jpeg) {
			readExif(filename);
		}
	}

	private void readExif(final String filename) throws IOException {
		final ImageMetadata metadata = Imaging.getMetadata(new ByteArrayInputStream(data), filename);
		if (!(metadata instanceof JpegImageMetadata)) {
			return;
		}
		final TiffImageMetadata tiff = ((JpegImageMetadata) metadata).getExif();
		if (tiff == null) {
			return;
		}
		exif = true;

		// Object, because a broken file can hold another type than short
		final Object value = tiff.getFieldValue(TiffTagConstants.TIFF_TAG_ORIENTATION);
		if (value instanceof Number) {
			orientation = ((Number) value).intValue();
		}

		final TiffImageMetadata.GpsInfo gps = tiff.getGpsInfo();
		if (gps != null) {
			final double gpsLat = gps.getLatitudeAsDegreesNorth();
			final double gpsLon = gps.getLongitudeAsDegreesEast();
			// some cameras write 0/0 or 0,0 when they have no position
			if (Math.abs(gpsLat) <= 90.0 && Math.abs(gpsLon) <= 180.0 && !(gpsLat == 0.0 && gpsLon == 0.0)) {
				lat = gpsLat;
				lon = gpsLon;
			}
		}
	}

	boolean isJpeg() {
		return jpeg;
	}

	boolean hasLocation() {
		return lat != null;
	}

	double getLat() {
		return lat;
	}

	double getLon() {
		return lon;
	}

	/**
	 * Returns the picture to attach: turned upright, and without EXIF and XMP so
	 * that the position is not published with the file.
	 */
	byte[] toAttachment() throws IOException {
		if (!exif) {
			return data;
		}
		if (orientation > 1 && orientation <= 8) {
			final byte[] upright = rotate();
			if (upright != null) {
				return upright;
			}
		}
		final ByteArrayOutputStream noExif = new ByteArrayOutputStream(data.length);
		new ExifRewriter().removeExifMetadata(data, noExif);
		final ByteArrayOutputStream noXmp = new ByteArrayOutputStream(data.length);
		new JpegXmpRewriter().removeXmpXml(noExif.toByteArray(), noXmp);
		return noXmp.toByteArray();
	}

	/** Returns null if Java cannot decode this kind of JPEG (e.g. CMYK). */
	private byte[] rotate() throws IOException {
		final BufferedImage source;
		try {
			source = ImageIO.read(new ByteArrayInputStream(data));
		} catch (final javax.imageio.IIOException e) {
			return null;
		}
		if (source == null) {
			return null;
		}
		final int w = source.getWidth();
		final int h = source.getHeight();
		final AffineTransform t;
		switch (orientation) {
		case 2:
			t = new AffineTransform(-1, 0, 0, 1, w, 0);
			break;
		case 3:
			t = new AffineTransform(-1, 0, 0, -1, w, h);
			break;
		case 4:
			t = new AffineTransform(1, 0, 0, -1, 0, h);
			break;
		case 5:
			t = new AffineTransform(0, 1, 1, 0, 0, 0);
			break;
		case 6:
			t = new AffineTransform(0, 1, -1, 0, h, 0);
			break;
		case 7:
			t = new AffineTransform(0, -1, -1, 0, h, w);
			break;
		default: // 8
			t = new AffineTransform(0, -1, 1, 0, 0, w);
			break;
		}
		final boolean swap = orientation >= 5;
		final BufferedImage upright = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
		final Graphics2D graphics = upright.createGraphics();
		graphics.drawImage(source, t, null);
		graphics.dispose();

		final ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
		final ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
			final ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality(0.9f);
			writer.setOutput(ios);
			writer.write(null, new IIOImage(upright, null, null), param);
		} finally {
			writer.dispose();
		}
		return out.toByteArray();
	}
}
