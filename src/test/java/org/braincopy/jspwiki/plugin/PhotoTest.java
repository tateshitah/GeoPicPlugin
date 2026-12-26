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
}
