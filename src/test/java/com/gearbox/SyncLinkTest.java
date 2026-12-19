package com.gearbox;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class SyncLinkTest
{
	@Test
	public void acceptsOnlyHttps()
	{
		assertNull(SyncLink.parse(null));
		assertNull(SyncLink.parse("  "));
		assertNull(SyncLink.parse("http://example.test/ingest?token=abc"));
		assertNull(SyncLink.parse("ftp://example.test/ingest"));
		assertNull(SyncLink.parse("not a link"));
	}

	@Test
	public void takesTheTokenParameterOutOfTheAddress()
	{
		SyncLink link = SyncLink.parse(" https://example.test/a/ingest?token=abc123&x=1#frag ");
		assertEquals("abc123", link.token);
		assertEquals("https://example.test/a/ingest?x=1", link.target.toString());
	}

	@Test
	public void keepsAnAddressWithoutToken()
	{
		SyncLink link = SyncLink.parse("https://example.test/ingest");
		assertNull(link.token);
		assertEquals("https://example.test/ingest", link.target.toString());
	}
}
