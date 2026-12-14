/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.alipay.common.tracer.core.appender.self;

import org.junit.Test;

import java.lang.reflect.Field;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.SimpleTimeZone;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * Checks timestamp compatibility across calls and logging threads.
 *
 * @author tianyafei
 */
public class TimestampTest {

    private static final String PATTERN = "yyyy-MM-dd HH:mm:ss.SSS";

    @Test
    public void formatsMillisecondsAndOutOfOrderTimes() {
        SimpleDateFormat reference = new SimpleDateFormat(PATTERN);
        for (long time : new long[] { 0, 1, 10, 999, 1000, -1, 1709251199999L, 1709251200000L, 0 }) {
            assertEquals(reference.format(time), Timestamp.format(time));
        }
    }

    @Test
    public void followsChangesToDefaultTimeZoneAndLocale() {
        TimeZone previousZone = TimeZone.getDefault();
        Locale previousLocale = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.US);
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            assertEquals("1970-01-01 00:00:00.007", Timestamp.format(7));
            TimeZone.setDefault(TimeZone.getTimeZone("GMT+08:00"));
            assertEquals("1970-01-01 08:00:00.007", Timestamp.format(7));
            Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("th-TH"));
            assertEquals(new SimpleDateFormat(PATTERN).format(7), Timestamp.format(7));
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previousLocale);
            TimeZone.setDefault(previousZone);
        }
    }

    @Test
    public void respectsLocaleTimeZoneWhenReusingFormatter() {
        TimeZone previousZone = TimeZone.getDefault();
        Locale previousLocale = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("en-US-u-tz-usnyc"));
            long time = 1709251200007L;
            for (String zone : new String[] { "Asia/Shanghai", "UTC" }) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                String expected = new SimpleDateFormat(PATTERN).format(time);
                assertEquals("First call in " + zone, expected, Timestamp.format(time));
                assertEquals("Cached call in " + zone, expected, Timestamp.format(time));
            }
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previousLocale);
            TimeZone.setDefault(previousZone);
        }
    }

    @Test
    public void reusesOnlyFormattersWithTheExpectedZone() throws Exception {
        TimeZone previousZone = TimeZone.getDefault();
        Locale previousLocale = Locale.getDefault(Locale.Category.FORMAT);
        ThreadLocal<?> cache = formatterCache();
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.US);
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Timestamp.format(0);
            SimpleDateFormat cached = (SimpleDateFormat) cache.get();
            assertEquals("1970-01-01 00:00:00.001", Timestamp.format(1));
            assertSame(cached, cache.get());

            // Simulate a JVM zone change during Calendar construction, followed by a reset.
            cached.setTimeZone(TimeZone.getTimeZone("GMT+08:00"));
            assertEquals("1970-01-01 00:00:00.002", Timestamp.format(2));
        } finally {
            cache.remove();
            TimeZone.setDefault(previousZone);
            Locale.setDefault(Locale.Category.FORMAT, previousLocale);
        }
    }

    @Test
    public void doesNotCacheApplicationDefinedTimeZones() throws Exception {
        TimeZone previousZone = TimeZone.getDefault();
        Locale previousLocale = Locale.getDefault(Locale.Category.FORMAT);
        ThreadLocal<?> cache = formatterCache();
        try {
            cache.remove();
            Locale.setDefault(Locale.Category.FORMAT, Locale.US);
            TimeZone.setDefault(new SimpleTimeZone(3600000, "Custom") {
                private static final long serialVersionUID = 1L;
            });
            assertEquals("1970-01-01 01:00:00.000", Timestamp.format(0));
            assertNull(cache.get());
        } finally {
            cache.remove();
            TimeZone.setDefault(previousZone);
            Locale.setDefault(Locale.Category.FORMAT, previousLocale);
        }
    }

    private static ThreadLocal<?> formatterCache() throws ReflectiveOperationException {
        Field field = Timestamp.class.getDeclaredField("FORMATTER");
        field.setAccessible(true);
        return (ThreadLocal<?>) field.get(null);
    }

    @Test
    public void isolatesConcurrentFormatting() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> tasks = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                final long base = i * 31536000000L;
                tasks.add(pool.submit(() -> {
                    SimpleDateFormat reference = new SimpleDateFormat(PATTERN);
                    start.await();
                    for (int j = 0; j < 1000; j++) {
                        long time = base + j * 1001L;
                        assertEquals(reference.format(time), Timestamp.format(time));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> task : tasks) {
                task.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
