package vn.karaoke.tv

import android.app.Application
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

class KaraokeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Dispatcher.init(this)
        PlayerHost.init(this)
        NewPipe.init(OkDownloader(), Localization("vi", "VN"), ContentCountry("VN"))
    }
}
