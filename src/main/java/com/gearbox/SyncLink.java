package com.gearbox;

import java.util.Objects;
import okhttp3.HttpUrl;

final class SyncLink
{
	static final String TOKEN_PARAMETER = "token";

	final HttpUrl target;
	final String token;

	SyncLink(HttpUrl target, String token)
	{
		this.target = target;
		this.token = token;
	}

	static SyncLink parse(String link)
	{
		if (link == null || link.trim().isEmpty())
		{
			return null;
		}
		HttpUrl url = HttpUrl.parse(link.trim());
		if (url == null || !url.isHttps())
		{
			return null;
		}
		String token = url.queryParameter(TOKEN_PARAMETER);
		HttpUrl target = url.newBuilder().removeAllQueryParameters(TOKEN_PARAMETER).fragment(null).build();
		return new SyncLink(target, token);
	}

	String key()
	{
		return target + "#" + token;
	}

	@Override
	public boolean equals(Object o)
	{
		return o instanceof SyncLink && key().equals(((SyncLink) o).key());
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(key());
	}
}
