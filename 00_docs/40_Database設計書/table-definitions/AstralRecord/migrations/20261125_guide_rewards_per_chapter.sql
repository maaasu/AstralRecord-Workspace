SET XACT_ABORT ON;
BEGIN TRANSACTION;

IF COL_LENGTH(N'dbo.account_guide_completion_reward', N'guide_id') IS NULL
BEGIN
    ALTER TABLE [dbo].[account_guide_completion_reward]
        ADD [guide_id] NVARCHAR(100) NOT NULL
            CONSTRAINT [DF_account_guide_completion_reward_guide_id] DEFAULT (N'beginner_onboarding') WITH VALUES;

    ALTER TABLE [dbo].[account_guide_completion_reward]
        DROP CONSTRAINT [PK_account_guide_completion_reward];

    EXEC (N'ALTER TABLE [dbo].[account_guide_completion_reward]
        ADD CONSTRAINT [PK_account_guide_completion_reward] PRIMARY KEY CLUSTERED ([account_id], [guide_id]);');
END;

COMMIT TRANSACTION;
