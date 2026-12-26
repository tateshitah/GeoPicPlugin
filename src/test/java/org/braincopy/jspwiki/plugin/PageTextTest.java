package org.braincopy.jspwiki.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

public class PageTextTest {

	@Test
	public void newPageHasMapAndPicture() {
		assertEquals("[国内旅行]\n!!!Abstract\nおいしい\n!!!Topics\n\n*Place\n34.693738, 135.502165\n"
				+ "[{OSM lat='34.693738' lon='135.502165'}]\n\n*Pic\n[{Image src='a.jpg' width='300' }]\n!!!Reference",
				PageText.create("国内旅行", "おいしい", 34.6937381, 135.5021651, "a.jpg"));
	}

	@Test
	public void newPageWithoutPlaceHasNoMap() {
		assertFalse(PageText.create("P", "d", null, null, "a.jpg").contains("OSM"));
	}

	@Test
	public void addPictureKeepsAllPicturesAndReference() {
		final String before = "text\n*Pic\n[{Image src='1.jpg'}]\n*Pic\n[{Image src='2.jpg'}]\n!!!Reference\n*link";
		assertEquals("text\n*Pic\n[{Image src='1.jpg'}]\n*Pic\n[{Image src='2.jpg'}]\n\nd\n*Place\n1.000000, 2.000000\n"
				+ "[{OSM lat='1.000000' lon='2.000000'}]\n\n*Pic\n[{Image src='3.jpg' width='300' }]\n!!!Reference\n*link",
				PageText.addPicture(before, "d", 1.0, 2.0, "3.jpg"));
	}

	@Test
	public void addToMapChangesOnlyThePagesParameter() {
		// the same page list also appears in the text, and has regex characters
		final String before = "A(1)/B and A(1)/B\n[{OSM lat='1' lon='2' pages='A(1)/B' zoom='3'}]\nA(1)/B end";
		assertEquals("A(1)/B and A(1)/B\n[{OSM lat='1' lon='2' pages='A(1)/B/たこ焼き' zoom='3'}]\nA(1)/B end",
				PageText.addToMap(before, "たこ焼き"));
	}

	@Test
	public void addToMapSkipsListedPagesAndPagesWithoutMap() {
		final String listed = "[{OSM pages='A/B'}]";
		assertEquals(listed, PageText.addToMap(listed, "B"));
		assertEquals("no map", PageText.addToMap("no map", "B"));
		assertEquals("[{OSM lat='1' lon='2'}] pages='A'", PageText.addToMap("[{OSM lat='1' lon='2'}] pages='A'", "B"));
	}
}
