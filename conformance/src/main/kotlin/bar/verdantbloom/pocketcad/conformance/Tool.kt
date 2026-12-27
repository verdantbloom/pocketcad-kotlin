package bar.verdantbloom.pocketcad.conformance

import bar.verdantbloom.pocketcad.core.CadException
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.core.Mesh
import bar.verdantbloom.pocketcad.core.Stl
import bar.verdantbloom.pocketcad.kernel.ManifoldKernel
import java.io.File
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    when {
        args.size in 2..3 && args[0] == "eval" -> try {
            Evaluator(ManifoldKernel()).use { evaluator ->
                val mesh = evaluator.evaluate(DocumentReader.read(File(args[1]).readText())).mesh
                println(describe(mesh))
                if (args.size == 3) File(args[2]).writeBytes(Stl.write(mesh))
            }
        } catch (e: CadException) {
            System.err.println("${e.code}: ${e.message}")
            exitProcess(1)
        }
        args.size == 2 && args[0] == "stl" -> println(describe(Stl.read(File(args[1]).readBytes())))
        else -> {
            System.err.println("usage: eval <document.pcad> [out.stl] | stl <file.stl>")
            exitProcess(2)
        }
    }
}

private fun describe(mesh: Mesh) =
    "triangles ${mesh.triangleCount}, volume ${mesh.volume} mm3" +
        if (mesh.isEmpty) "" else ", from ${mesh.bounds.min} to ${mesh.bounds.max}"
