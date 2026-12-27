# GeoPicPlugin

A JSPWiki plugin that makes a draft page from a picture. It shows an upload form. The new page gets the
picture, its place read from the Exif of the picture, and a map
([OSM plugin](https://github.com/tateshitah/jspwiki-osm-plugin)). The page is also added to the map of the parent page.

Version 0.9.0 is for JSPWiki 3.0.x (Tomcat 10.1, Java 17 or later).

# Installation

1. Build with `mvn package`.
2. Remove the old `gp-jspwiki-plugin-*.jar` and `commons-imaging-*.jar` from `WEB-INF/lib` of JSPWiki, if any.
3. Put `target/gp-jspwiki-plugin-0.9.0.jar` into `WEB-INF/lib` and restart Tomcat. commons-imaging is included in the jar.

# Usage

    [{GeoPicPlugin pages='Travel/Japan'}]

* pages: names of the parent pages to choose from, separated by `/`. The default is the page with the plugin.

In the form, check "I use Exif" to take the place from the picture, or enter the latitude and longitude.

* Exif can be read only from JPEG files.
* If there is no place in the Exif, nothing is saved and the form shows a message.
* While the form is open, it keeps the session alive, so that the upload is not refused after 10 minutes.
* If the page already exists, the picture is added to it.
* The parent page is updated only if it has a map with a list, such as `[{OSM pages='A/B'}]`.
* Exif and XMP are removed from the attached picture, and the picture is turned upright.
* JPEG and PNG pictures over 1 MB are made smaller until they fit in 1 MB. The place is read before that.
* A request can have up to 100 MB. `jspwiki.attachment.maxsize`, `allowed` and `forbidden` also apply.
