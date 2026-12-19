package com.gearbox;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.function.LongSupplier;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * One small JPEG per chosen event (big loot, death, level-up), at most a few an hour and never two within a minute.
 * The image is scaled down and encoded in memory, sent once to the link's screenshot address and then dropped:
 * nothing is written to disk and a failed send is not retried.
 */
@Slf4j
final class Screenshots
{
	static final int MAX_WIDTH = 960;
	static final float QUALITY = 0.6f;
	static final int MAX_BYTES = 400_000;
	static final long MIN_GAP_MS = 60_000L;
	static final long HOUR_MS = 3_600_000L;
	static final String PATH = "screenshot-ingest";
	private static final MediaType JPEG = MediaType.parse("image/jpeg");

	private final OkHttpClient http;
	private final LongSupplier clock;
	private final ArrayDeque<Long> taken = new ArrayDeque<>();
	private boolean busy;
	private long busySince;
	private SyncLink refusedLink;

	Screenshots(OkHttpClient http, LongSupplier clock)
	{
		this.http = http;
		this.clock = clock;
	}

	/** Reserves a shot when the hourly cap and the one-minute gap allow it. */
	synchronized boolean reserve(int perHour)
	{
		long now = clock.getAsLong();
		for (Iterator<Long> it = taken.iterator(); it.hasNext(); )
		{
			if (now - it.next() >= HOUR_MS)
			{
				it.remove();
			}
		}
		if (busy && now - busySince > MIN_GAP_MS)
		{
			busy = false;
		}
		if (busy || perHour <= 0 || taken.size() >= perHour || !taken.isEmpty() && now - taken.peekLast() < MIN_GAP_MS)
		{
			return false;
		}
		taken.addLast(now);
		busy = true;
		busySince = now;
		return true;
	}

	/** The capture was abandoned before an upload began. */
	synchronized void release()
	{
		busy = false;
	}

	/** True when the server refused this link (403); no more shots go to it until {@link #clear()}. */
	synchronized boolean refused(SyncLink link)
	{
		return link != null && link.equals(refusedLink);
	}

	private synchronized void refuse(SyncLink link)
	{
		refusedLink = link;
	}

	synchronized void clear()
	{
		taken.clear();
		busy = false;
		// A link saved again (or a new one) gets a fresh try after a 403.
		refusedLink = null;
	}

	/** The screenshot address next to the Sync link's address, or null. */
	static HttpUrl target(SyncLink link)
	{
		return link == null || link.token == null ? null : link.target.resolve(PATH);
	}

	/** Scaled-down JPEG bytes of a frame, or null when it cannot be made small enough. */
	static byte[] jpeg(Image frame)
	{
		int w = frame.getWidth(null);
		int h = frame.getHeight(null);
		if (w <= 0 || h <= 0)
		{
			return null;
		}
		double scale = Math.min(1.0, (double) MAX_WIDTH / w);
		int sw = Math.max(1, (int) (w * scale));
		int sh = Math.max(1, (int) (h * scale));
		BufferedImage rgb = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = rgb.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(frame, 0, 0, sw, sh, null);
		g.dispose();
		Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
		if (!writers.hasNext())
		{
			return null;
		}
		ImageWriter writer = writers.next();
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes))
		{
			ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality(QUALITY);
			writer.setOutput(out);
			writer.write(null, new IIOImage(rgb, null, null), param);
		}
		catch (IOException e)
		{
			return null;
		}
		finally
		{
			writer.dispose();
		}
		byte[] b = bytes.toByteArray();
		return b.length == 0 || b.length > MAX_BYTES ? null : b;
	}

	/** Sends one shot; the reservation ends when the answer (or failure) arrives. */
	void upload(SyncLink link, String kind, String accountHash, String eventId, byte[] jpg)
	{
		HttpUrl url = target(link);
		if (url == null || jpg == null || refused(link))
		{
			release();
			return;
		}
		MultipartBody.Builder body = new MultipartBody.Builder().setType(MultipartBody.FORM)
			.addFormDataPart("token", link.token)
			.addFormDataPart("kind", kind)
			.addFormDataPart("captured_at", Long.toString(clock.getAsLong() / 1000L))
			.addFormDataPart("account_hash", accountHash);
		if (eventId != null)
		{
			body.addFormDataPart("event_id", eventId);
		}
		body.addFormDataPart("file", kind + ".jpg", RequestBody.create(JPEG, jpg));
		Request request = new Request.Builder().url(url).post(body.build()).build();
		http.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Screenshot upload failed", e);
				release();
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				if (response.code() == 403)
				{
					refuse(link);
				}
				response.close();
				release();
			}
		});
	}
}
