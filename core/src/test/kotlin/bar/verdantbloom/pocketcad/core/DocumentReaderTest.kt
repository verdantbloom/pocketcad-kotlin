package bar.verdantbloom.pocketcad.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DocumentReaderTest {
    private val box = """{"id":"a","type":"box","x":1,"y":2,"z":3}"""

    private fun doc(features: String, root: String = "a", format: String = "pocketcad", version: String = "1") =
        """{"format":"$format","version":$version,"name":"n","features":[$features],"root":"$root"}"""

    private fun rejects(text: String, mentions: String, feature: String? = null) {
        val e = assertFailsWith<CadException>(text) { DocumentReader.read(text) }
        assertEquals(ErrorCode.INVALID, e.code)
        assertTrue(mentions in e.message.orEmpty(), "\"${e.message}\" should mention \"$mentions\"")
        assertEquals(feature, e.featureId, e.message)
    }

    @Test fun readsEveryFeatureType() {
        val d = DocumentReader.read(
            doc(
                """$box,
                {"id":"c","type":"cylinder","r":1,"h":2,"segments":8},
                {"id":"s","type":"sphere","r":1,"segments":8.0},
                {"id":"e","type":"extrude","points":[[0,0],[1,0],[0,1]],"h":2},
                {"id":"t","type":"transform","input":"a","translate":[1,2,3],"rotate":[4,5,6]},
                {"id":"u","type":"union","inputs":["a","c"]},
                {"id":"d","type":"subtract","inputs":["u","s"]},
                {"id":"i","type":"intersect","inputs":["d","e","t"]}""",
                root = "i",
            ),
        )
        assertEquals(8, d.features.size)
        assertEquals(Box("a", 1.0, 2.0, 3.0), d.features[0])
        assertEquals(Transform("t", "a", Vec3(1.0, 2.0, 3.0), Vec3(4.0, 5.0, 6.0)), d.features[4])
        assertEquals(BooleanOp.SUBTRACT, assertIs<Combine>(d.features[6]).op)
    }

    @Test fun keepsUnknownFields() {
        val text = """{"format":"pocketcad","version":1,"name":"n","features":[""" +
            """{"id":"a","type":"box","x":1.50,"y":2,"z":3,"future":[1,null]}],"root":"a","other":{"keep":true}}"""
        assertEquals(text, DocumentReader.read(text).toJson())
    }

    @Test fun rejectsBadDocuments() {
        rejects("", "JSON")
        rejects("{", "JSON")
        rejects("[]", "not a pocketcad document")
        rejects(doc(box, format = "other"), "format")
        rejects(doc(box, version = "3"), "Version 3")
        rejects(doc(box, version = "1.5"), "Version 1.5")
        rejects(doc(box, version = "\"1\""), "version")
        rejects("""{"format":"pocketcad","version":1,"root":"a"}""", "features")
        rejects("""{"format":"pocketcad","version":1,"features":[$box]}""", "root")
        rejects(doc(box, root = "zzz"), "zzz")
        rejects(doc("7"), "number 1")
    }

    @Test fun rejectsBadIds() {
        rejects(doc("""{"type":"box","x":1,"y":2,"z":3}"""), "id")
        rejects(doc("$box,$box"), "more than one", "a")
        rejects(doc("""{"id":"a b","type":"box","x":1,"y":2,"z":3}"""), "malformed", "a b")
        rejects(doc("""{"id":"","type":"box","x":1,"y":2,"z":3}"""), "malformed", "")
        val long = "x".repeat(65)
        rejects(doc("""{"id":"$long","type":"box","x":1,"y":2,"z":3}"""), "malformed", long.take(64))
        DocumentReader.read(doc(box.replace("\"a\"", "\"${"x".repeat(64)}\""), root = "x".repeat(64)))
    }

    @Test fun rejectsBadFields() {
        rejects(doc("""{"id":"a"}"""), "type", "a")
        rejects(doc("""{"id":"a","type":"teapot"}"""), "teapot", "a")
        rejects(doc("""{"id":"a","type":"box","x":1,"y":2}"""), "\"z\"", "a")
        for (bad in listOf("0", "-1", "-0.0", "1e999", "\"5\"", "null", "true", "NaN", "Infinity", "0x10", "1f")) {
            rejects(doc("""{"id":"a","type":"box","x":1,"y":2,"z":$bad}"""), "\"z\"", "a")
        }
        for (bad in listOf("2", "1025", "8.5", "-8", "null")) {
            rejects(doc("""{"id":"a","type":"sphere","r":1,"segments":$bad}"""), "segments", "a")
            rejects(doc("""{"id":"a","type":"cylinder","r":1,"h":1,"segments":$bad}"""), "segments", "a")
        }
        rejects(doc("""$box,{"id":"t","type":"transform","input":"a","translate":[0,0],"rotate":[0,0,0]}"""), "translate", "t")
        rejects(doc("""$box,{"id":"t","type":"transform","input":"a","translate":[0,0,0],"rotate":[0,0,1e999]}"""), "rotate", "t")
    }

    @Test fun rejectsBadInputs() {
        rejects(doc("""$box,{"id":"u","type":"union","inputs":[]}"""), "empty", "u")
        rejects(doc("""$box,{"id":"u","type":"union"}"""), "inputs", "u")
        rejects(doc("""$box,{"id":"u","type":"union","inputs":["a","a"]}"""), "more than once", "u")
        rejects(doc("""$box,{"id":"u","type":"union","inputs":["a","b"]}"""), "\"b\"", "u")
        rejects(doc("""$box,{"id":"u","type":"union","inputs":["u"]}"""), "earlier", "u")
        rejects(doc("""{"id":"u","type":"union","inputs":["a"]},$box"""), "earlier", "u")
        rejects(doc("""$box,{"id":"u","type":"union","inputs":[1]}"""), "not a feature id", "u")
        rejects(doc("""$box,{"id":"t","type":"transform","translate":[0,0,0],"rotate":[0,0,0]}"""), "input", "t")
    }

    @Test fun rejectsBadPolygons() {
        fun polygon(points: String, mentions: String) =
            rejects(doc("""{"id":"a","type":"extrude","points":$points,"h":1}"""), mentions, "a")
        polygon("[[0,0],[1,0]]", "fewer than 3")
        polygon("[[0,0],[1,0],[1,0],[0,1]]", "repeats point 2")
        polygon("[[0,0],[1,0],[0,1],[0,0]]", "first point")
        polygon("[[0,0],[1,0],[2,0]]", "no area")
        polygon("[[0,0],[10,0],[2,10],[8,10]]", "crosses")
        polygon("[[0,0],[10,0],[5,5],[10,10],[0,10],[5,5]]", "touches")
        polygon("[[0,0],[10,0],[20,0],[10,0],[10,10]]", "touches")
        polygon("[[0,0],[10,0],[10,10],[5,0],[0,10]]", "touches")
        polygon("[[0,0],[1],[0,1]]", "pair")
        polygon("7", "points")
    }
}
