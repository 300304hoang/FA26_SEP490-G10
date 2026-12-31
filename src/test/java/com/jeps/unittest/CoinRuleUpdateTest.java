package com.jeps.unittest;

import com.jeps.modules.coin.dto.CoinRewardRuleForm;
import com.jeps.modules.coin.entity.CoinRewardRule;
import com.jeps.modules.coin.entity.CoinRewardEvent;
import com.jeps.modules.user.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import com.jeps.modules.coin.exception.CoinException;
import com.jeps.modules.coin.service.CoinRecordStore;
import com.jeps.modules.coin.service.impl.CoinManagerServiceImpl;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CoinRuleUpdateTest {
    @Test
    void rewardHistoryClampsBeforeLookingUpUsers() {
        var records = mock(CoinRecordStore.class);
        var service = new CoinManagerServiceImpl(records, mock(UserRepository.class));
        var event = CoinRewardEvent.builder().userId(1L).rewardEventId(1L).build();
        when(records.findAll("REWARD_EVENT", CoinRewardEvent.class)).thenReturn(Collections.nCopies(11, event));
        var page = service.getRewardEvents(PageRequest.of(999, 10));
        assertThat(page.getNumber()).isOne();
        assertThat(page.getTotalElements()).isEqualTo(11);
        assertThat(page.getContent()).hasSize(1);
    }

    @Test
    void onlyRewardSettingsCanChange() {
        var records = mock(CoinRecordStore.class);
        var service = new CoinManagerServiceImpl(records, null);
        var rule = CoinRewardRule.builder().ruleId(1L).ruleCode("QUIZ_QUIZ_RESULT").activityType("QUIZ").build();
        when(records.findForUpdate("REWARD_RULE", 1L, CoinRewardRule.class)).thenReturn(Optional.of(rule));
        var form = new CoinRewardRuleForm();
        form.setRewardAmount(7L);
        form.setDisplayName("Luyện tập");
        form.setRuleCode("OTHER");
        form.setActivityType("QUIZ");
        assertThatThrownBy(() -> service.updateRewardRule(1L, form)).isInstanceOf(CoinException.class);
        form.setRuleCode("QUIZ_QUIZ_RESULT");
        form.setActivityType("EXAM");
        assertThatThrownBy(() -> service.updateRewardRule(1L, form)).isInstanceOf(CoinException.class);
        assertThat(rule.getRuleCode()).isEqualTo("QUIZ_QUIZ_RESULT");
        assertThat(rule.getActivityType()).isEqualTo("QUIZ");
        form.setActivityType("QUIZ");
        service.updateRewardRule(1L, form);
        assertThat(rule.getRewardAmount()).isEqualTo(7L);
        verify(records).save("REWARD_RULE", 1L, null, null, rule);
    }
}
