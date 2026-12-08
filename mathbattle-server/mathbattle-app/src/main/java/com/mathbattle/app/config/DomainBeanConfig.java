package com.mathbattle.app.config;

import com.mathbattle.domain.application.AuthUseCase;
import com.mathbattle.domain.application.CatalogUseCase;
import com.mathbattle.domain.application.ErrorbookUseCase;
import com.mathbattle.domain.application.LeaderboardUseCase;
import com.mathbattle.domain.application.ModelAssetUseCase;
import com.mathbattle.domain.application.PracticeUseCase;
import com.mathbattle.domain.application.UserProfileUseCase;
import com.mathbattle.domain.errorbook.RuleBasedWeaknessAdvisor;
import com.mathbattle.domain.errorbook.WeaknessAdvisorPort;
import com.mathbattle.domain.port.BattleHistoryPort;
import com.mathbattle.domain.port.CatalogRepositoryPort;
import com.mathbattle.domain.port.ErrorbookRepositoryPort;
import com.mathbattle.domain.port.LeaderboardPort;
import com.mathbattle.domain.port.ObjectStoragePort;
import com.mathbattle.domain.port.PracticeSessionPort;
import com.mathbattle.domain.port.TokenServicePort;
import com.mathbattle.domain.port.UserRepositoryPort;
import com.mathbattle.domain.port.WeChatAuthPort;
import com.mathbattle.domain.question.QuestionRecipeRegistry;
import com.mathbattle.domain.question.QuestionSetAssembler;
import com.mathbattle.infra.config.MathBattleProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class DomainBeanConfig {

    @Bean
    public QuestionRecipeRegistry questionRecipeRegistry() {
        return new QuestionRecipeRegistry();
    }

    @Bean
    public QuestionSetAssembler questionSetAssembler(QuestionRecipeRegistry registry) {
        return new QuestionSetAssembler(registry);
    }

    @Bean
    public WeaknessAdvisorPort weaknessAdvisorPort() {
        return new RuleBasedWeaknessAdvisor();
    }

    @Bean
    public AuthUseCase authUseCase(
            UserRepositoryPort userRepo,
            WeChatAuthPort weChatAuth,
            TokenServicePort tokenService,
            ObjectStoragePort objectStorage,
            LeaderboardPort leaderboard,
            MathBattleProperties props
    ) {
        return new AuthUseCase(
                userRepo, weChatAuth, tokenService, objectStorage, leaderboard,
                props.auth() != null && props.auth().devMockEnabled()
        );
    }

    @Bean
    public UserProfileUseCase userProfileUseCase(
            UserRepositoryPort userRepo,
            LeaderboardPort leaderboard,
            ObjectStoragePort objectStorage,
            BattleHistoryPort historyPort
    ) {
        return new UserProfileUseCase(userRepo, leaderboard, objectStorage, historyPort);
    }

    @Bean
    public CatalogUseCase catalogUseCase(CatalogRepositoryPort catalogRepo) {
        return new CatalogUseCase(catalogRepo);
    }

    @Bean
    public PracticeUseCase practiceUseCase(
            CatalogRepositoryPort catalogRepo,
            QuestionSetAssembler assembler,
            PracticeSessionPort sessionPort,
            ErrorbookRepositoryPort errorbookRepo
    ) {
        return new PracticeUseCase(catalogRepo, assembler, sessionPort, errorbookRepo);
    }

    @Bean
    public ErrorbookUseCase errorbookUseCase(
            ErrorbookRepositoryPort errorbookRepo,
            CatalogRepositoryPort catalogRepo,
            PracticeSessionPort sessionPort,
            WeaknessAdvisorPort weaknessAdvisor
    ) {
        return new ErrorbookUseCase(errorbookRepo, catalogRepo, sessionPort, weaknessAdvisor);
    }

    @Bean
    public LeaderboardUseCase leaderboardUseCase(LeaderboardPort leaderboard) {
        return new LeaderboardUseCase(leaderboard);
    }

    @Bean
    public ModelAssetUseCase modelAssetUseCase(ObjectStoragePort objectStorage) {
        return new ModelAssetUseCase(objectStorage);
    }
}
