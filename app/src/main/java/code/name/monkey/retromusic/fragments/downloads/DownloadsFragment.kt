package code.name.monkey.retromusic.fragments.downloads

import android.Manifest
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ActivityDownloadQueueBinding
import code.name.monkey.retromusic.downloads.DownloadForm
import code.name.monkey.retromusic.downloads.DownloadsScreen
import code.name.monkey.retromusic.fragments.LibraryViewModel
import org.koin.androidx.viewmodel.ext.android.activityViewModel

class DownloadsFragment : Fragment(R.layout.activity_download_queue) {

    private val libraryViewModel: LibraryViewModel by activityViewModel()

    private var form: DownloadForm? = null
    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            form?.onStoragePermission(granted)
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val binding = ActivityDownloadQueueBinding.bind(view)
        libraryViewModel.getFabMargin().observe(viewLifecycleOwner) {
            binding.root.updatePadding(bottom = it)
        }
        DownloadsScreen(requireContext(), binding, viewLifecycleOwner).bind()
        form = DownloadForm(requireContext(), binding) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }.also { it.bind() }
    }

    override fun onDestroyView() {
        form = null
        super.onDestroyView()
    }
}
