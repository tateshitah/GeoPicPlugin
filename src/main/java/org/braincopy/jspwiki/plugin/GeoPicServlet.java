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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.Permission;
import java.util.Properties;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.wiki.api.core.Context;
import org.apache.wiki.api.core.ContextEnum;
import org.apache.wiki.api.core.Engine;
import org.apache.wiki.api.core.Page;
import org.apache.wiki.api.core.Session;
import org.apache.wiki.api.exceptions.RedirectException;
import org.apache.wiki.api.exceptions.WikiException;
import org.apache.wiki.api.spi.Wiki;
import org.apache.wiki.attachment.AttachmentManager;
import org.apache.wiki.attachment.AttachmentServlet;
import org.apache.wiki.auth.AuthorizationManager;
import org.apache.wiki.auth.permissions.PermissionFactory;
import org.apache.wiki.auth.permissions.WikiPermission;
import org.apache.wiki.http.filter.CsrfProtectionFilter;
import org.apache.wiki.pages.PageManager;
import org.apache.wiki.parser.MarkupParser;
import org.apache.wiki.util.TextUtil;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;

/**
 * Receives the form of {@link GeoPicPlugin}, makes a draft page from the
 * picture and attaches the picture to it.
 * <p>
 * JSPWiki's CsrfProtectionFilter reads the token with getParameter(). For a
 * multipart form this works only because of the MultipartConfig annotation,
 * which lets the container parse the body. Without it every upload is refused
 * before it reaches this servlet.
 */
@WebServlet("/gpupload")
@MultipartConfig(maxRequestSize = GeoPicServlet.MAX_REQUEST_SIZE)
public class GeoPicServlet extends AttachmentServlet {

	private static final long serialVersionUID = 2L;
	private static final Logger LOG = LogManager.getLogger(GeoPicServlet.class);

	static final long MAX_REQUEST_SIZE = 100L * 1024 * 1024;

	/** Topic of the session messages that GeoPicPlugin shows above its form. */
	static final String MESSAGE_TOPIC = "geopic";

	private Engine engine;

	@Override
	public void init(final ServletConfig config) throws ServletException {
		super.init(config);
		engine = Wiki.engine().find(config);
	}

	/**
	 * The open form calls this to keep the session alive. Looking up the session is
	 * enough for that. Answers 403 if the form belongs to a session that has ended.
	 */
	@Override
	public void doGet(final HttpServletRequest req, final HttpServletResponse res) throws IOException {
		final String token = req.getHeader(CsrfProtectionFilter.ANTICSRF_PARAM);
		if (token == null) {
			res.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
			return;
		}
		final boolean valid = req.getSession(false) != null
				&& Wiki.session().find(engine, req).antiCsrfToken().equals(token);
		res.setStatus(valid ? HttpServletResponse.SC_NO_CONTENT : HttpServletResponse.SC_FORBIDDEN);
	}

	@Override
	public void doPost(final HttpServletRequest req, final HttpServletResponse res) throws IOException {
		try {
			res.sendRedirect(upload(req));
		} catch (final RedirectException e) {
			Wiki.session().find(engine, req).addMessage(MESSAGE_TOPIC, e.getMessage());
			res.sendRedirect(e.getRedirect());
		}
	}

	/**
	 * Everything is checked before the first page is written, so that a refused
	 * upload leaves nothing behind.
	 *
	 * @return URL of the page with the picture
	 * @throws RedirectException with a message for the user, if the upload is
	 *                           refused
	 */
	@Override
	protected String upload(final HttpServletRequest req) throws RedirectException, IOException {
		String formUrl = viewUrl(engine.getFrontPage());
		try {
			final String formPage = field(req, "page");
			if (pages().wikiPageExists(formPage)) {
				formUrl = viewUrl(formPage);
			}

			final Session session = Wiki.session().find(engine, req);
			if (!session.antiCsrfToken().equals(field(req, CsrfProtectionFilter.ANTICSRF_PARAM))) {
				throw new RedirectException("Your session has expired. Please try again.", formUrl);
			}

			final Part file = req.getPart("content");
			if (file == null || file.getSize() == 0) {
				throw new RedirectException("Please select a file.", formUrl);
			}
			final String filename = AttachmentManager.validateFileName(decode(req, file.getSubmittedFileName()));

			final String parent = field(req, "parent_page");
			if (!pages().wikiPageExists(parent)) {
				throw new RedirectException("The parent page does not exist: " + parent, formUrl);
			}

			String name = field(req, "name");
			final boolean isNew = !pages().wikiPageExists(name);
			if (isNew) {
				// the same rule as for a link, otherwise no link could lead to the page
				name = MarkupParser.cleanLink(name);
			}
			if (name.isEmpty()) {
				throw new RedirectException("Please enter a page name.", formUrl);
			}
			final Page page = pages().wikiPageExists(name) ? pages().getPage(name)
					: Wiki.contents().page(engine, name);
			final boolean create = !pages().wikiPageExists(name);
			checkPermissions(session, page, create, formUrl);

			final Photo photo = readPhoto(file, filename, formUrl);
			Double lat = null;
			Double lon = null;
			if ("1".equals(field(req, "useExif"))) {
				if (!photo.isJpeg()) {
					throw new RedirectException("Exif can be used only with JPEG files.", formUrl);
				}
				if (!photo.hasLocation()) {
					throw new RedirectException("This picture has no location in its Exif. "
							+ "Uncheck \"I use Exif\" and enter the latitude and longitude, or leave them empty.",
							formUrl);
				}
				lat = photo.getLat();
				lon = photo.getLon();
			} else {
				lat = coordinate(field(req, "lat"), 90.0, "latitude", formUrl);
				lon = coordinate(field(req, "lon"), 180.0, "longitude", formUrl);
				if ((lat == null) != (lon == null)) {
					throw new RedirectException("Please enter both latitude and longitude.", formUrl);
				}
			}

			final String description = field(req, "description");
			final Context context = Wiki.context().create(engine, req, page);

			final byte[] attachment = photo.toAttachment();
			checkFile(context, filename, attachment.length, formUrl);

			final String text = create ? PageText.create(parent, description, lat, lon, filename)
					: PageText.addPicture(pages().getPureText(page), description, lat, lon, filename);
			// The page first, because JSPWiki attaches files only to existing pages.
			pages().saveText(context, text);
			executeUpload(context, new ByteArrayInputStream(attachment), filename, formUrl, name, null,
					attachment.length);

			if (text.contains("[{OSM")) {
				addToParentMap(req, session, parent, name);
			}
			return viewUrl(name);
		} catch (final RedirectException e) {
			throw e;
		} catch (final WikiException e) {
			LOG.warn("Upload failed", e);
			throw new RedirectException("Upload failed: " + e.getMessage(), formUrl);
		} catch (final ServletException e) {
			throw new IOException("Not a file upload", e);
		}
	}

	private Photo readPhoto(final Part file, final String filename, final String formUrl)
			throws RedirectException, IOException {
		final byte[] data;
		try (InputStream in = file.getInputStream()) {
			data = in.readAllBytes();
		}
		try {
			return new Photo(data, filename);
		} catch (final IOException e) {
			LOG.info("Unreadable picture {}", filename, e);
			throw new RedirectException("The picture could not be read: " + e.getMessage(), formUrl);
		}
	}

	/** The rules of executeUpload(), which come too late there: the page is already written. */
	private void checkFile(final Context context, final String filename, final long size, final String formUrl)
			throws RedirectException {
		if (context.hasAdminPermissions()) {
			return;
		}
		final Properties props = engine.getWikiProperties();
		final int maxSize = TextUtil.getIntegerProperty(props, AttachmentManager.PROP_MAXSIZE, Integer.MAX_VALUE);
		if (size > maxSize) {
			throw new RedirectException("File exceeds maximum size (" + maxSize + " bytes)", formUrl);
		}
		final String allowed = TextUtil.getStringProperty(props, AttachmentManager.PROP_ALLOWEDEXTENSIONS, "");
		final String forbidden = TextUtil.getStringProperty(props, AttachmentManager.PROP_FORBIDDENEXTENSIONS, "");
		if (hasExtension(filename, forbidden) || !allowed.isBlank() && !hasExtension(filename, allowed)) {
			throw new RedirectException("Files of this type may not be uploaded to this wiki", formUrl);
		}
	}

	private static boolean hasExtension(final String filename, final String extensions) {
		for (final String extension : extensions.toLowerCase().trim().split("\\s+")) {
			if (!extension.isEmpty() && filename.toLowerCase().endsWith(extension)) {
				return true;
			}
		}
		return false;
	}

	private void checkPermissions(final Session session, final Page page, final boolean create, final String formUrl)
			throws RedirectException {
		if (!isAllowed(session, PermissionFactory.getPagePermission(page, "modify"))
				|| create && !isAllowed(session, new WikiPermission(engine.getApplicationName(), "createPages"))) {
			throw new RedirectException("You have no permission to edit this page: " + page.getName(), formUrl);
		}
	}

	private boolean isAllowed(final Session session, final Permission permission) {
		return engine.getManager(AuthorizationManager.class).checkPermission(session, permission);
	}

	/** Adds the page to the map of the parent page, if the parent has such a map. */
	private void addToParentMap(final HttpServletRequest req, final Session session, final String parent,
			final String name) throws WikiException {
		final Page parentPage = pages().getPage(parent);
		if (!isAllowed(session, PermissionFactory.getPagePermission(parentPage, "edit"))) {
			LOG.info("No permission to add {} to the map of {}", name, parent);
			return;
		}
		final String content = pages().getPureText(parentPage);
		final String updated = PageText.addToMap(content, name);
		if (!updated.equals(content)) {
			pages().saveText(Wiki.context().create(engine, req, parentPage), updated);
		}
	}

	private static Double coordinate(final String text, final double max, final String label, final String formUrl)
			throws RedirectException {
		if (text.isEmpty()) {
			return null;
		}
		try {
			final double value = Double.parseDouble(text);
			if (Math.abs(value) <= max) {
				return value;
			}
		} catch (final NumberFormatException e) {
			// same message as for a value out of range
		}
		throw new RedirectException("Wrong " + label + ": " + text, formUrl);
	}

	private PageManager pages() {
		return engine.getManager(PageManager.class);
	}

	private String viewUrl(final String page) {
		return engine.getURL(ContextEnum.PAGE_VIEW.getRequestContext(), page, null);
	}

	/**
	 * Reads a form field as UTF-8. getParameter() would use the default encoding
	 * of the container, which can break Japanese text.
	 */
	private static String field(final HttpServletRequest req, final String name) throws IOException, ServletException {
		final Part part = req.getPart(name);
		if (part == null) {
			return "";
		}
		try (InputStream in = part.getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
		}
	}

	/** The container reads the file name as ISO-8859-1 if no encoding is set. */
	private static String decode(final HttpServletRequest req, final String filename) {
		if (filename != null && req.getCharacterEncoding() == null) {
			return new String(filename.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
		}
		return filename;
	}
}
