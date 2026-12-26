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

import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the wiki text of the pages. It has no dependency on the wiki engine.
 */
final class PageText {

	private static final String NL = "\n";
	private static final String REFERENCE = "!!!Reference";
	private static final Pattern OSM_PLUGIN = Pattern.compile("\\[\\{OSM\\b.*?\\}\\]", Pattern.DOTALL);
	private static final Pattern PAGES_PARAM = Pattern.compile("\\bpages\\s*=\\s*(['\"])((?:\\\\.|(?!\\1)[^\\\\])*)\\1",
			Pattern.DOTALL);

	private PageText() {
	}

	/** Draft of a new page. lat and lon are null when the place is unknown. */
	static String create(final String parent, final String description, final Double lat, final Double lon,
			final String filename) {
		return "[" + parent + "]" + NL + "!!!Abstract" + NL + description + NL + "!!!Topics" + NL + NL
				+ place(lat, lon) + picture(filename) + REFERENCE;
	}

	/** Adds a picture to an existing page, and the place if the page has no map. */
	static String addPicture(final String content, final String description, final Double lat, final Double lon,
			final String filename) {
		final String added = NL + description + NL + (content.contains("[{OSM") ? "" : place(lat, lon))
				+ picture(filename);
		final int reference = content.indexOf(REFERENCE);
		if (reference < 0) {
			return content + added + REFERENCE + NL;
		}
		return content.substring(0, reference) + added + content.substring(reference);
	}

	/**
	 * Adds a page to the "pages" parameter of the first OSM plugin that has one.
	 * Returns the content unchanged if there is none or if the page is listed.
	 */
	static String addToMap(final String content, final String page) {
		final Matcher osm = OSM_PLUGIN.matcher(content);
		while (osm.find()) {
			final Matcher param = PAGES_PARAM.matcher(content).region(osm.start(), osm.end());
			if (param.find()) {
				final String pages = param.group(2);
				final String escaped = page.replace("'", "\\'").replace("\"", "\\\"");
				if (Arrays.asList(pages.split("/")).contains(escaped)) {
					return content;
				}
				return content.substring(0, param.end(2)) + (pages.isEmpty() ? "" : "/") + escaped
						+ content.substring(param.end(2));
			}
		}
		return content;
	}

	private static String place(final Double lat, final Double lon) {
		if (lat == null || lon == null) {
			return "";
		}
		final String latText = String.format(Locale.ROOT, "%.6f", lat);
		final String lonText = String.format(Locale.ROOT, "%.6f", lon);
		return "*Place" + NL + latText + ", " + lonText + NL + "[{OSM lat='" + latText + "' lon='" + lonText + "'}]"
				+ NL + NL;
	}

	private static String picture(final String filename) {
		return "*Pic" + NL + "[{Image src='" + filename + "' width='300' }]" + NL;
	}
}
