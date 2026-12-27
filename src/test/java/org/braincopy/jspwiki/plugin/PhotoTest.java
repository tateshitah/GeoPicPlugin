package org.braincopy.jspwiki.plugin;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;

import org.apache.commons.imaging.formats.jpeg.exif.ExifRewriter;
import org.apache.commons.imaging.formats.tiff.constants.TiffTagConstants;
import org.apache.commons.imaging.formats.tiff.write.TiffOutputSet;
import org.junit.jupiter.api.Test;

public class PhotoTest {

	/** 80x40, the left half is red and the right half is blue. */
	private static byte[] jpeg() throws Exception {
		final BufferedImage image = new BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB);
		final Graphics2D g = image.createGraphics();
		g.setColor(Color.RED);
		g.fillRect(0, 0, 40, 40);
		g.setColor(Color.BLUE);
		g.fillRect(40, 0, 40, 40);
		g.dispose();
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "jpeg", out);
		return out.toByteArray();
	}

	private static byte[] withExif(final Integer orientation, final Double lat, final Double lon) throws Exception {
		final TiffOutputSet set = new TiffOutputSet();
		if (orientation != null) {
			set.getOrCreateRootDirectory().add(TiffTagConstants.TIFF_TAG_ORIENTATION, orientation.shortValue());
		} else {
			set.getOrCreateRootDirectory().add(TiffTagConstants.TIFF_TAG_MAKE, "camera");
		}
		if (lat != null) {
			set.setGpsInDegrees(lon, lat);
		}
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		new ExifRewriter().updateExifMetadataLossless(jpeg(), out, set);
		return out.toByteArray();
	}

	@Test
	public void readsLocation() throws Exception {
		final Photo photo = new Photo(withExif(1, -33.8568, 151.2153), "a.jpg");
		assertTrue(photo.hasLocation());
		assertEquals(-33.8568, photo.getLat(), 1e-5);
		assertEquals(151.2153, photo.getLon(), 1e-5);
	}

	@Test
	public void attachmentHasNoLocation() throws Exception {
		for (final int orientation : new int[] { 1, 6 }) {
			final byte[] attached = new Photo(withExif(orientation, 35.0, 139.0), "a.jpg").toAttachment();
			assertFalse(new Photo(attached, "a.jpg").hasLocation());
		}
	}

	@Test
	public void exifWithoutOrientationOrLocation() throws Exception {
		final Photo photo = new Photo(withExif(null, null, null), "a.jpg");
		assertFalse(photo.hasLocation());
		assertTrue(photo.toAttachment().length > 0);
		assertFalse(new Photo(withExif(1, 0.0, 0.0), "a.jpg").hasLocation());
	}

	@Test
	public void filesWithoutExifAreNotChanged() throws Exception {
		assertArrayEquals(jpeg(), new Photo(jpeg(), "a.jpg").toAttachment());
		final byte[] other = "not a picture".getBytes();
		assertFalse(new Photo(other, "a.png").isJpeg());
		assertArrayEquals(other, new Photo(other, "a.png").toAttachment());
	}

	@Test
	public void turnsPictureUpright() throws Exception {
		// where the red half has to be: x, y in the 80x40 or 40x80 result
		final int[][] red = { { 1, 10, 20 }, { 2, 70, 20 }, { 3, 70, 20 }, { 4, 10, 20 }, { 5, 20, 10 }, { 6, 20, 10 },
				{ 7, 20, 70 }, { 8, 20, 70 } };
		for (final int[] r : red) {
			final BufferedImage image = ImageIO
					.read(new ByteArrayInputStream(new Photo(withExif(r[0], null, null), "a.jpg").toAttachment()));
			assertEquals(r[0] >= 5 ? 40 : 80, image.getWidth(), "width for orientation " + r[0]);
			final Color c = new Color(image.getRGB(r[1], r[2]));
			assertTrue(c.getRed() > 200 && c.getBlue() < 60, "orientation " + r[0] + ": " + c);
		}
	}

	/** Noise, which compresses badly, with a red area in the top left corner. */
	private static byte[] large(final String format, final int w, final int h) throws Exception {
		final BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		final java.util.Random random = new java.util.Random(1);
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				image.setRGB(x, y, x < w / 4 && y < h / 4 ? 0xff0000 : random.nextInt(0x1000000));
			}
		}
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, format, out);
		return out.toByteArray();
	}

	@Test
	public void largeJpegIsMadeSmaller() throws Exception {
		final byte[] original = large("jpeg", 3000, 2000);
		assertTrue(original.length > Photo.MAX_ATTACHMENT_SIZE);
		final TiffOutputSet set = new TiffOutputSet();
		set.getOrCreateRootDirectory().add(TiffTagConstants.TIFF_TAG_ORIENTATION, (short) 6);
		set.setGpsInDegrees(139.0, 35.0);
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		new ExifRewriter().updateExifMetadataLossless(original, out, set);

		final Photo photo = new Photo(out.toByteArray(), "a.jpg");
		assertTrue(photo.hasLocation());
		assertEquals(35.0, photo.getLat(), 1e-5);
		final byte[] attached = photo.toAttachment();
		assertTrue(attached.length <= Photo.MAX_ATTACHMENT_SIZE, "size " + attached.length);
		assertFalse(new Photo(attached, "a.jpg").hasLocation());
		final BufferedImage image = ImageIO.read(new ByteArrayInputStream(attached));
		assertEquals(1.5, (double) image.getHeight() / image.getWidth(), 0.02);
		// turned by 90 degrees, so the red corner is now at the top right
		final Color c = new Color(image.getRGB(image.getWidth() * 9 / 10, image.getHeight() / 10));
		assertTrue(c.getRed() > 200 && c.getBlue() < 60, c.toString());
	}

	@Test
	public void largeFilesWithoutExifAndPngAreMadeSmaller() throws Exception {
		for (final String format : new String[] { "jpeg", "png" }) {
			final byte[] attached = new Photo(large(format, 1500, 1000), "a." + format).toAttachment();
			assertTrue(attached.length <= Photo.MAX_ATTACHMENT_SIZE, format + " size " + attached.length);
			assertEquals("png".equals(format), attached[1] == 'P');
			assertEquals(1.5, (double) ImageIO.read(new ByteArrayInputStream(attached)).getWidth()
					/ ImageIO.read(new ByteArrayInputStream(attached)).getHeight(), 0.02);
		}
	}
}
