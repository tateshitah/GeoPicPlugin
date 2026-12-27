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
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

import javax.imageio.IIOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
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

	/** Larger pictures are made smaller (1 MB). */
	static final int MAX_ATTACHMENT_SIZE = 1000 * 1000;

	/** Width or height that a picture gets at most when it is made smaller. */
	private static final int MAX_SIDE = 2560;

	/** Pictures with more pixels are read coarsely, to save memory. */
	private static final int MAX_DECODED_PIXELS = 16 * 1000 * 1000;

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
	 * Returns the picture to attach: turned upright, not larger than
	 * {@link #MAX_ATTACHMENT_SIZE}, and without EXIF and XMP so that the position is
	 * not published with the file. Only JPEG and PNG files can be made smaller.
	 */
	byte[] toAttachment() throws IOException {
		final boolean turn = orientation > 1 && orientation <= 8;
		if (!turn && data.length <= MAX_ATTACHMENT_SIZE) {
			return withoutMetadata();
		}
		if (!turn && jpeg) {
			// a large EXIF, such as a thumbnail, can be the only reason for the size
			final byte[] stripped = withoutMetadata();
			if (stripped.length <= MAX_ATTACHMENT_SIZE) {
				return stripped;
			}
		}
		final byte[] redrawn;
		// one at a time, because a decoded picture needs a lot of memory
		synchronized (Photo.class) {
			redrawn = redraw();
		}
		return redrawn != null ? redrawn : withoutMetadata();
	}

	private byte[] withoutMetadata() throws IOException {
		if (!exif) {
			return data;
		}
		final ByteArrayOutputStream noExif = new ByteArrayOutputStream(data.length);
		new ExifRewriter().removeExifMetadata(data, noExif);
		final ByteArrayOutputStream noXmp = new ByteArrayOutputStream(data.length);
		new JpegXmpRewriter().removeXmpXml(noExif.toByteArray(), noXmp);
		return noXmp.toByteArray();
	}

	/**
	 * Turns the picture upright and makes it smaller until it fits.
	 *
	 * @return null if this is not a JPEG or PNG file, or Java cannot decode it (e.g.
	 *         CMYK)
	 */
	private byte[] redraw() throws IOException {
		BufferedImage image;
		final boolean png;
		try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
			final Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
			if (!readers.hasNext()) {
				return null;
			}
			final ImageReader reader = readers.next();
			try {
				png = "png".equalsIgnoreCase(reader.getFormatName());
				if (!png && !jpeg) {
					return null;
				}
				reader.setInput(in);
				final double pixels = (double) reader.getWidth(0) * reader.getHeight(0);
				final int step = Math.max(1, (int) Math.ceil(Math.sqrt(pixels / MAX_DECODED_PIXELS)));
				final ImageReadParam param = reader.getDefaultReadParam();
				param.setSourceSubsampling(step, step, 0, 0);
				image = reader.read(0, param);
			} finally {
				reader.dispose();
			}
		} catch (final IIOException e) {
			return null;
		}

		int side = Math.max(image.getWidth(), image.getHeight());
		if (data.length > MAX_ATTACHMENT_SIZE) {
			side = Math.min(side, MAX_SIDE);
		}
		while (true) {
			image = shrink(image, side, png);
			final BufferedImage upright = turn(image);
			byte[] result = null;
			for (final float quality : png ? new float[] { 1f } : new float[] { 0.9f, 0.8f }) {
				result = encode(upright, png, quality);
				if (result.length <= MAX_ATTACHMENT_SIZE) {
					return result;
				}
			}
			if (side < 100) {
				return result;
			}
			side = side * 4 / 5;
		}
	}

	/** Halves the picture as often as possible first, because one big step looks rough. */
	private static BufferedImage shrink(final BufferedImage source, final int side, final boolean alpha) {
		BufferedImage image = source;
		int current = Math.max(image.getWidth(), image.getHeight());
		while (current > side) {
			final int next = Math.max(side, (current + 1) / 2);
			final int w = Math.max(1, (int) Math.round((double) image.getWidth() * next / current));
			final int h = Math.max(1, (int) Math.round((double) image.getHeight() * next / current));
			final BufferedImage smaller = new BufferedImage(w, h,
					alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
			final Graphics2D graphics = smaller.createGraphics();
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			graphics.drawImage(image, 0, 0, w, h, null);
			graphics.dispose();
			image = smaller;
			current = next;
		}
		return image;
	}

	private BufferedImage turn(final BufferedImage source) {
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
		case 8:
			t = new AffineTransform(0, -1, 1, 0, 0, w);
			break;
		default:
			if (source.getType() == BufferedImage.TYPE_INT_RGB || source.getType() == BufferedImage.TYPE_INT_ARGB) {
				return source;
			}
			t = new AffineTransform();
			break;
		}
		final boolean swap = orientation >= 5 && orientation <= 8;
		final BufferedImage upright = new BufferedImage(swap ? h : w, swap ? w : h,
				jpeg ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
		final Graphics2D graphics = upright.createGraphics();
		graphics.drawImage(source, t, null);
		graphics.dispose();
		return upright;
	}

	private static byte[] encode(final BufferedImage image, final boolean png, final float quality)
			throws IOException {
		final ByteArrayOutputStream out = new ByteArrayOutputStream(MAX_ATTACHMENT_SIZE);
		if (png) {
			ImageIO.write(image, "png", out);
			return out.toByteArray();
		}
		final ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
			final ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality(quality);
			writer.setOutput(ios);
			writer.write(null, new IIOImage(image, null, null), param);
		} finally {
			writer.dispose();
		}
		return out.toByteArray();
	}
}
