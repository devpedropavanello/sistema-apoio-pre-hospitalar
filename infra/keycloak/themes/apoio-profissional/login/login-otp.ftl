<#import "template.ftl" as layout>
<#import "field.ftl" as field>
<#import "buttons.ftl" as buttons>
<@layout.registrationLayout displayMessage=!messagesPerField.existsError('totp'); section>
<!-- template: login-otp.ftl -->

    <#if section="header">
        ${msg("apoioOtpTitulo")}
    <#elseif section="form">
        <p id="apoio-otp-instrucao" class="apoio-otp-instrucao">${msg("apoioOtpInstrucao")}</p>
        <form id="kc-otp-login-form" class="${properties.kcFormClass!}" onsubmit="login.disabled = true; return true;" action="${url.loginAction}" method="post">
            <input id="selectedCredentialId" type="hidden" name="selectedCredentialId" value="${otpLogin.selectedCredentialId!''}">
            <#if otpLogin.userOtpCredentials?size gt 1>
                <div class="${properties.kcFormGroupClass!}">
                    <div class="${properties.kcInputWrapperClass!} apoio-otp-credenciais" role="group" aria-label="${msg("apoioOtpCredenciais")}">
                        <#list otpLogin.userOtpCredentials as otpCredential>
                            <#assign credencialSelecionada = otpCredential.id == (otpLogin.selectedCredentialId!'')>
                            <button type="button" id="kc-otp-credential-${otpCredential?index}" class="${properties.kcLoginOTPListClass!}<#if credencialSelecionada> ${properties.kcLoginOTPListSelectedClass!}</#if>"
                                    aria-pressed="${credencialSelecionada?c}"
                                    onclick="toggleOTP(${otpCredential?index}, '${otpCredential.id}')">
                                <span class="${properties.kcLoginOTPListItemHeaderClass!}">
                                    <span class="${properties.kcLoginOTPListItemIconBodyClass!}">
                                      <i class="${properties.kcLoginOTPListItemIconClass!}" aria-hidden="true"></i>
                                    </span>
                                    <span class="${properties.kcLoginOTPListItemTitleClass!}">${otpCredential.userLabel}</span>
                                </span>
                            </button>
                        </#list>
                    </div>
                </div>
            </#if>

            <@field.input name="otp" label=msg("loginOtpOneTime") autocomplete="one-time-code" fieldName="totp" autofocus=true />

            <@buttons.actionGroup>
                <@buttons.button id="kc-login" name="login" label="apoioOtpAcao" />
            </@buttons.actionGroup>
        </form>
        <script>
            <#outputformat "JavaScript">
            function toggleOTP(index, value) {
                // select the clicked OTP credential
                document.getElementById("selectedCredentialId").value = value;
                // remove selected class from all OTP credentials
                Array.from(document.getElementsByClassName(${properties.kcLoginOTPListSelectedClass!?c})).map(i => i.classList.remove(${properties.kcLoginOTPListSelectedClass!?c}));
                document.querySelectorAll("[id^='kc-otp-credential-']").forEach(i => i.setAttribute("aria-pressed", "false"));
                // add selected class to the clicked OTP credential
                document.getElementById("kc-otp-credential-" + index).classList.add(${properties.kcLoginOTPListSelectedClass!?c});
                document.getElementById("kc-otp-credential-" + index).setAttribute("aria-pressed", "true");
            }
            </#outputformat>
        </script>
    </#if>
</@layout.registrationLayout>