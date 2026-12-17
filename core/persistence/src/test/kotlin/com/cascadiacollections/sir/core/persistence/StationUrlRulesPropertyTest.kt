package com.cascadiacollections.sir.core.persistence

import assertk.assertThat
import assertk.assertions.isGreaterThan
import java.io.File
import kotlin.random.Random
import org.junit.Test

/**
 * Seeded property test for [StationUrlRules]: addresses built from the parts that split the
 * rules on some client (punycode that does or does not decode, Unicode hosts, characters IDNA
 * maps to a delimiter, percent escapes in hosts, invisible characters, credentials, IPv6 with
 * and without a zone, ports). `URL_RULES_RUNS` raises the run count (default 2000);
 * `URL_RULES_SEED` picks another seed.
 */
class StationUrlRulesPropertyTest {

    private val runs = System.getenv("URL_RULES_RUNS")?.toIntOrNull() ?: DEFAULT_RUNS
    private val seed = System.getenv("URL_RULES_SEED")?.toLongOrNull() ?: DEFAULT_SEED

    @Test
    fun `every rule takes the same station addresses`() {
        val random = Random(seed)
        repeat(runs) { run ->
            val text = address(random)
            try {
                StationUrlRules.check(text)
            } catch (error: AssertionError) {
                throw AssertionError("Run $run of seed $seed: ${error.message}", error)
            }
        }
    }

    /**
     * The committed inputs, read as UTF-8 text: Jazzer's replay reads their bytes its own way,
     * so the non-ASCII hosts in ShoutKit's corpus would not reach the rules as written.
     */
    @Test
    fun `the committed inputs agree as text`() {
        val directory = checkNotNull(javaClass.getResource("StationUrlRulesFuzzTestInputs/urlRules")) { "inputs" }
        val files = File(directory.toURI()).listFiles().orEmpty().sortedBy { it.name }
        assertThat(files.size, "committed inputs").isGreaterThan(MIN_COMMITTED_INPUTS)
        for (file in files) {
            file.readText().split('\n').forEach(StationUrlRules::check)
        }
    }

    private fun address(random: Random): String = buildString {
        append(random.pick(SCHEMES))
        if (random.nextInt(4) == 0) append(random.pick(USERINFO))
        append(host(random))
        if (random.nextInt(3) == 0) append(random.pick(PORTS))
        repeat(random.nextInt(3)) { append(random.pick(PATHS)) }
        if (random.nextInt(8) == 0) append(random.pick(ODD))
    }

    private fun host(random: Random): String = when (random.nextInt(4)) {
        0 -> random.pick(IPS)
        else -> List(random.nextInt(1, 4)) { label(random) }.joinToString(".")
    }

    private fun label(random: Random): String = buildString {
        repeat(random.nextInt(1, 4)) {
            append(if (random.nextInt(3) == 0) random.pick(ODD) else random.pick(LABELS))
        }
    }

    private fun <T> Random.pick(items: List<T>): T = items[nextInt(items.size)]

    private companion object {
        const val DEFAULT_RUNS = 2000
        const val DEFAULT_SEED = 331L
        const val MIN_COMMITTED_INPUTS = 7

        val SCHEMES = listOf("http://", "https://", "HTTP://", "HtTpS://", "http:/", "http:", "ftp://", "http:///")
        val USERINFO = listOf("user@", "user:pw@", ":@", "@", ":%90:@", "us%90er@", "a@b@", "%40@", "u＠")
        val IPS = listOf(
            "[2001:db8::1]", "[::1]", "[fe80::1%25en0]", "[fe80::1%en0]", "[]", "[::ffff:1.2.3.4]",
            "1.2.3.4", "1.", "0x7f.1", "1.2.3.4.5", "[2001:db8::1"
        )
        val LABELS = listOf(
            "ice", "example", "radio", "xn--a", "xn--", "xn--bcher-kva", "XN--BCHER-KVA", "xn--l(-0fu",
            "bücher", "İ", "stream", "a_b", "www", "1", "xn--bbciaom_frouf-kr66a", "xn--zz-", "-"
        )
        val ODD = listOf(
            "／", "＠", "℀", "．", "。", "%40", "%41", "%6B", "%2e", "%25", "﻿",
            "​", "­", " ", "\t", "　", "\\", "'", "\"", "<", ">", "`", "%", "%%", "?", "#",
            ":", "@", "[", "]", "\u0000", "\u007F", "�", "\uD800", "é"
        )
        val PORTS = listOf(":8000", ":80", ":443", ":0", ":99999", ":", ":8a", ":+1")
        val PATHS = listOf(
            "/", "/live", "/stream.mp3", "/listen.pls", "?token=SECRET", "?sid=1&t=2", "#frag", "/a'b",
            "/a%20b", "/;stream.nsv", "//x", "/..", "/%90", "/ü", "?a='b'", "#'x'"
        )
    }
}
