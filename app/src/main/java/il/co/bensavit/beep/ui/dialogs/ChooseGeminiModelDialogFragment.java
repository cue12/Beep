package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.SettingsViewModel;

/**
 * Modal DialogFragment allowing selection of available Google Gemini cloud models.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (DialogFragment UI instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Gemini Model Picker Dialog</li>
 *   <li><b>Statefulness:</b> Stateful (Manages model list view items)</li>
 * </ul>
 */
public class ChooseGeminiModelDialogFragment extends DialogFragment {

    public static final String KEY_REQUEST_KEY = "request_key";
    public static final String ARG_APPLY_TO_GLOBAL_SETTINGS = "apply_to_global_settings";
    private static final String DEFAULT_REQUEST_KEY = "ChooseGeminiModelResult";
    private static final String KEY_SELECTED_MODEL = "selected_model";

    public static ChooseGeminiModelDialogFragment newInstance(String requestKey) {
        return newInstance(requestKey, true);
    }

    public static ChooseGeminiModelDialogFragment newInstance(String requestKey, boolean applyToGlobalSettings) {
        ChooseGeminiModelDialogFragment fragment = new ChooseGeminiModelDialogFragment();
        Bundle args = new Bundle();
        args.putString(KEY_REQUEST_KEY, requestKey);
        args.putBoolean(ARG_APPLY_TO_GLOBAL_SETTINGS, applyToGlobalSettings);
        fragment.setArguments(args);
        return fragment;
    }

    private SettingsViewModel viewModel;
    private ArrayAdapter<String> adapter;
    private final List<String> modelList = new ArrayList<>();
    private String selectedModel;

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        viewModel = new ViewModelProvider(requireActivity()).get(SettingsViewModel.class);
        String currentModel = viewModel.getGeminiModelName();
        selectedModel = (savedInstanceState != null) 
                ? savedInstanceState.getString(KEY_SELECTED_MODEL, currentModel) 
                : currentModel;

        View view = getLayoutInflater().inflate(R.layout.dialog_choose_gemini_model, null);
        TextView currentModelView = view.findViewById(R.id.text_current_model);
        TextView keyWarningView = view.findViewById(R.id.text_key_warning);
        View progressBar = view.findViewById(R.id.progress_fetching);
        ListView listView = view.findViewById(R.id.list_gemini_models);

        listView.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        adapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_single_choice, modelList);
        listView.setAdapter(adapter);

        // Populate model list initially
        List<String> cachedModels = viewModel.geminiModels.getValue();
        updateCurrentModelLabel(currentModelView, currentModel, cachedModels);
        updateModelList(cachedModels);
        adapter.notifyDataSetChanged();

        int selectedIndex = getSelectedIndex(selectedModel);
        if (selectedIndex != -1) {
            listView.setItemChecked(selectedIndex, true);
        }

        listView.setOnItemClickListener((parent, v, position, id) -> {
            if (position >= 0 && position < modelList.size()) {
                selectedModel = modelList.get(position);
                listView.setItemChecked(position, true);
            }
        });

        viewModel.isFetchingGeminiModels.removeObservers(this);
        viewModel.isFetchingGeminiModels.observe(this, isFetching -> {
            if (isFetching != null && progressBar != null) {
                progressBar.setVisibility(isFetching ? View.VISIBLE : View.GONE);
            }
        });

        viewModel.geminiModels.removeObservers(this);
        viewModel.geminiModels.observe(this, models -> {
            String updatedCurrentModel = viewModel.getGeminiModelName();
            updateCurrentModelLabel(currentModelView, updatedCurrentModel, models);
            updateModelList(models);
            adapter.notifyDataSetChanged();

            int index = getSelectedIndex(selectedModel);
            if (index != -1) {
                listView.setItemChecked(index, true);
            }
        });

        if (viewModel.getGeminiApiKey().isEmpty()) {
            if (keyWarningView != null) {
                keyWarningView.setVisibility(View.VISIBLE);
            }
        } else if (cachedModels == null || cachedModels.isEmpty()) {
            viewModel.fetchGeminiModels();
        }

        String requestKey = (getArguments() != null)
                ? getArguments().getString(KEY_REQUEST_KEY, DEFAULT_REQUEST_KEY)
                : DEFAULT_REQUEST_KEY;
        boolean applyToGlobalSettings = (getArguments() == null)
                || getArguments().getBoolean(ARG_APPLY_TO_GLOBAL_SETTINGS, true);

        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_choose_gemini_model_title)
                .setView(view)
                .setPositiveButton(R.string.dialog_gemini_config_save, (dialog, which) -> {
                    if (selectedModel != null && !selectedModel.isEmpty()) {
                        if (applyToGlobalSettings) {
                            viewModel.setGeminiModel(selectedModel);
                        }
                        Bundle result = new Bundle();
                        result.putString("selected_model", selectedModel);
                        getParentFragmentManager().setFragmentResult(requestKey, result);
                    }
                })
                .setNegativeButton(R.string.button_cancel, null)
                .create();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(KEY_SELECTED_MODEL, selectedModel);
    }

    private void updateModelList(List<String> fetchedModels) {
        modelList.clear();
        modelList.add("auto");
        if (fetchedModels != null) {
            for (String m : fetchedModels) {
                if (m != null && !"auto".equalsIgnoreCase(m) && !modelList.contains(m)) {
                    modelList.add(m);
                }
            }
        }
    }

    private void updateCurrentModelLabel(TextView label, String currentModel, List<String> availableModels) {
        String normalizedCurrent = currentModel != null && currentModel.startsWith("models/")
                ? currentModel.substring("models/".length()) : currentModel;
        boolean available = normalizedCurrent == null
                || normalizedCurrent.isEmpty()
                || "auto".equalsIgnoreCase(normalizedCurrent)
                || (availableModels != null && availableModels.contains(normalizedCurrent));
        int messageRes = available
                ? R.string.dialog_choose_gemini_model_current
                : R.string.dialog_choose_gemini_model_unavailable;
        label.setText(getString(messageRes, currentModel));
    }

    private int getSelectedIndex(String modelName) {
        if (modelName == null) return -1;
        String normalized = modelName.startsWith("models/") ? modelName.substring("models/".length()) : modelName;
        for (int index = 0; index < modelList.size(); index++) {
            if (Objects.equals(modelList.get(index), normalized) || Objects.equals(modelList.get(index), modelName)) {
                return index;
            }
        }
        return -1;
    }
}
