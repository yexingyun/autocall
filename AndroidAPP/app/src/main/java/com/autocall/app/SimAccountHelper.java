package com.autocall.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SimAccountHelper {
    private SimAccountHelper() {
    }

    static List<SimAccount> getAvailableAccounts(Context context) {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) {
            return Collections.emptyList();
        }

        TelecomManager telecomManager = context.getSystemService(TelecomManager.class);
        SubscriptionManager subscriptionManager = context.getSystemService(SubscriptionManager.class);
        if (telecomManager == null || subscriptionManager == null) {
            return Collections.emptyList();
        }

        List<SubscriptionInfo> subscriptions =
                subscriptionManager.getActiveSubscriptionInfoList();
        if (subscriptions == null || subscriptions.isEmpty()) {
            return Collections.emptyList();
        }

        List<PhoneAccountHandle> phoneAccounts = telecomManager.getCallCapablePhoneAccounts();
        List<SimAccount> accounts = new ArrayList<>();
        for (PhoneAccountHandle handle : phoneAccounts) {
            PhoneAccount phoneAccount = telecomManager.getPhoneAccount(handle);
            if (phoneAccount == null
                    || !phoneAccount.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION)) {
                continue;
            }

            int subscriptionId;
            try {
                subscriptionId = Integer.parseInt(handle.getId());
            } catch (NumberFormatException exception) {
                continue;
            }

            for (SubscriptionInfo subscription : subscriptions) {
                if (subscription.getSubscriptionId() == subscriptionId) {
                    int slotIndex = subscription.getSimSlotIndex();
                    if (slotIndex < 0) {
                        break;
                    }
                    CharSequence displayName = subscription.getDisplayName();
                    String label = "SIM 卡 " + (slotIndex + 1);
                    if (displayName != null && displayName.length() > 0) {
                        label += "（" + displayName + "）";
                    }
                    accounts.add(new SimAccount(handle, slotIndex, label));
                    break;
                }
            }
        }
        accounts.sort((first, second) -> Integer.compare(first.slotIndex, second.slotIndex));
        return accounts;
    }

    static PhoneAccountHandle findForSlot(Context context, int slotIndex) {
        for (SimAccount account : getAvailableAccounts(context)) {
            if (account.slotIndex == slotIndex) {
                return account.handle;
            }
        }
        return null;
    }

    static final class SimAccount {
        final PhoneAccountHandle handle;
        final int slotIndex;
        final String label;

        SimAccount(PhoneAccountHandle handle, int slotIndex, String label) {
            this.handle = handle;
            this.slotIndex = slotIndex;
            this.label = label;
        }
    }
}
