
// Included after the pinned clone. GEQ stays disabled. Use its zero-gain
// headroom for every surround seed, including those measured with EQ on.
void atmos_tx_bass(void *tdas, int level) {
    TdasCloneState *state = initialized_clone_state(tdas);
    refresh_measured_module_activation(tdas, state);
    uint8_t *base = (uint8_t *)tdas;
    uint8_t *bass = base + k_module_layout[10].state_offset;
    apply_geq_headroom_to_states(base + TDAS_DOWNMIX_STATE_OFFSET,
                                 base + TDAS_OUTPUT_STATE_OFFSET, bass, state);

    // The ring must still advance by the skipped stage's delay. Without
    // these strides the next 32-frame block reads unrelated delay history.
    const TdasActiveSeed *seed = &k_tdas_active_seeds[select_active_seed_index(state)];
    if (!state->params[9][0])
        store_module_status_delay(tdas, 4, 0, seed->module_delays[4]);
    if (level == 0) {
        store_module_status_delay(tdas, 10, 0, seed->module_delays[10]);
        return;
    }
    // Word 28 holds the neutral gain set above.
    for (size_t i = 0; i < TDAS_ACTIVE_SEED_CASE_COUNT; ++i) {
        const TdasActiveSeedCase *item = &k_tdas_active_seed_cases[i];
        if (item->sample_rate_enum == 0 && item->channel_count == 2 &&
            item->rumbler_param2 == 2 * level - 1) {
            memcpy(bass, k_tdas_active_seeds[item->seed_index].rumbler_state, 28 * sizeof(int32_t));
            return;
        }
    }
}
