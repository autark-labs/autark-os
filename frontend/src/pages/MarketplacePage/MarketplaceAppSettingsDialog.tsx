import { useState } from 'react';
import { Check, Settings2 } from 'lucide-react';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { ProjectDarkControlButton, ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import { cn } from '@/lib/utils';
import type { DiscoverInstallIssue, DiscoverSetupInput, DiscoverSetupSchema } from '@/types/discover';

type MarketplaceAppSettingsDialogProps = {
  appName: string;
  answers: Record<string, unknown>;
  issues?: DiscoverInstallIssue[];
  onAnswersChange: (answers: Record<string, unknown>) => void;
  onOpenChange: (open: boolean) => void;
  open: boolean;
  schema: DiscoverSetupSchema;
};

export function customizableInputs(schema: DiscoverSetupSchema, answers: Record<string, unknown>) {
  return schema.inputs.filter((input) => {
    const needsAppDecision = input.tier === 'app_specific' || (input.tier === 'required' && isEmptyDefault(input.defaultValue));
    return (needsAppDecision || (['accessMode', 'backupPolicy'].includes(input.id) && input.options.length > 1)) && shouldShowInput(input, answers);
  });
}

export function hasCustomizations(schema: DiscoverSetupSchema, answers: Record<string, unknown>) {
  return customizableInputs(schema, answers).length > 0;
}

export function MarketplaceAppSettingsDialog({ open, ...props }: MarketplaceAppSettingsDialogProps) {
  return (
    <Dialog onOpenChange={props.onOpenChange} open={open}>
      <DialogContent className="max-h-[88dvh] overflow-y-auto border-slate-600 bg-slate-800 text-slate-50 shadow-xl shadow-slate-950/25 sm:max-w-lg">
        <AppSettingsForm key={props.schema.appId} {...props} />
      </DialogContent>
    </Dialog>
  );
}

// Mount the draft with the dialog content so even the first focus sees the saved answers.
function AppSettingsForm({
  appName,
  answers,
  issues = [],
  onAnswersChange,
  onOpenChange,
  schema,
}: Omit<MarketplaceAppSettingsDialogProps, 'open'>) {
  const [draftAnswers, setDraftAnswers] = useState<Record<string, unknown>>(answers);
  const inputs = customizableInputs(schema, draftAnswers);

  function updateAnswer(inputId: string, value: unknown) {
    setDraftAnswers((current) => ({ ...current, [inputId]: value }));
  }

  function saveSettings() {
    onAnswersChange(draftAnswers);
    onOpenChange(false);
  }

  return (
    <>
      <DialogHeader>
        <div className="flex items-center gap-2 text-cyan-200">
          <Settings2 className="size-4" />
          <span className="text-xs font-semibold uppercase tracking-wide">App settings</span>
        </div>
        <DialogTitle className="text-xl text-white">Configure {appName}</DialogTitle>
        <DialogDescription className="leading-6 text-slate-300">
          Choose how to use this app. Autark-OS manages its storage. Saving here won’t start the installation.
        </DialogDescription>
      </DialogHeader>

      <div className="grid gap-4">
        {inputs.map((input) => (
          <AppSettingField
            input={input}
            key={input.id}
            onChange={(value) => updateAnswer(input.id, value)}
            problem={issues.find((issue) => issue.fieldId === input.id)}
            value={draftAnswers[input.id]}
          />
        ))}
      </div>

      <DialogFooter className="gap-2 sm:gap-2">
        <ProjectDarkControlButton onClick={() => onOpenChange(false)} type="button">Cancel</ProjectDarkControlButton>
        <ProjectPrimaryButton onClick={saveSettings} type="button">
          <Check className="size-4" />
          Save settings
        </ProjectPrimaryButton>
      </DialogFooter>
    </>
  );
}

function AppSettingField({
  input,
  onChange,
  problem,
  value,
}: {
  input: DiscoverSetupInput;
  onChange: (value: unknown) => void;
  problem?: DiscoverInstallIssue;
  value: unknown;
}) {
  const selectedOption = input.options.find((option) => option.value === value);
  const inputId = `discover-app-setting-${input.id}`;

  return (
    <div className="grid min-w-0 gap-2 rounded-xl border border-slate-600 bg-slate-700/45 p-3">
      <label className="text-sm font-semibold text-white" htmlFor={inputId}>{input.label}</label>
      {input.type === 'choice' ? (
        <Select value={String(value ?? '')} onValueChange={onChange}>
          <SelectTrigger className={cn('data-[size=default]:h-auto min-h-10 w-full min-w-0 whitespace-normal text-left border-slate-500 bg-slate-800 text-slate-50', problem && 'border-orange-400/60')} id={inputId}>
            <SelectValue placeholder="Choose an option" />
          </SelectTrigger>
          <SelectContent position="popper" className="w-(--radix-select-trigger-width) overflow-y-auto border-slate-600 bg-slate-800 text-slate-50">
            {input.options.map((option) => (
              <SelectItem className="focus:bg-slate-700 focus:text-white" key={option.value} value={option.value}>
                {option.label}{option.recommended ? ' (Recommended)' : ''}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      ) : (
        <Input
          className={cn('min-h-10 w-full min-w-0 border-slate-500 bg-slate-800 text-slate-50 placeholder:text-slate-400', problem && 'border-orange-400/60')}
          id={inputId}
          inputMode={input.type === 'number-or-auto' ? 'numeric' : undefined}
          onChange={(event) => onChange(input.type === 'number-or-auto' ? normalizeNumberOrAuto(event.target.value) : event.target.value)}
          type="text"
          value={String(value ?? '')}
        />
      )}
      <p className={cn('text-xs leading-5 text-slate-300', problem && 'text-orange-200')}>
        {problem?.message || selectedOption?.description || input.help}
      </p>
    </div>
  );
}

function isEmptyDefault(value: unknown) {
  return value === null || value === undefined || value === '';
}

function shouldShowInput(input: DiscoverSetupInput, answers: Record<string, unknown>) {
  if (!input.showWhen || Object.keys(input.showWhen).length === 0) {
    return true;
  }
  return Object.entries(input.showWhen).every(([fieldId, expected]) => answers[fieldId] === expected);
}

function normalizeNumberOrAuto(value: string) {
  const trimmed = value.trim();
  if (!trimmed || trimmed.toLowerCase() === 'auto') {
    return 'auto';
  }
  return Number(trimmed);
}
