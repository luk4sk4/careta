package app.careta

import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject

/** On Android a new file takes the place of the old one. On Windows, renaming doesn't do that, so there every second save was lost in the tests. */
@Implements(AtomicFile::class)
class WholeFile {
    @RealObject private lateinit var real: AtomicFile
    @Implementation fun finishWrite(out: FileOutputStream?) { out ?: return; out.fd.sync(); out.close(); Files.move(File(real.baseFile.path + ".new").toPath(), real.baseFile.toPath(), StandardCopyOption.REPLACE_EXISTING) }
}
